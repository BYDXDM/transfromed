#include <jni.h>
#include <android/log.h>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaExtractor.h>
#include <media/NdkMediaFormat.h>
#include <lame.h>

#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include <errno.h>
#include <time.h>

#define TAG "LamePipeline"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

static pthread_mutex_t g_init_mutex = PTHREAD_MUTEX_INITIALIZER;

/* LAME 的 init_log_table 懒加载非线程安全：JNI_OnLoad 单线程先初始化一次 */
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) vm; (void) reserved;
    extern void init_log_table(void);
    init_log_table();
    return JNI_VERSION_1_6;
}

/* lame_init + lame_init_params 串行执行，避免其它内部懒初始化在并发首跑时竞态 */
static lame_t init_lame_serialized(int sampleRate, int channels, int bitrateKbps, int quality) {
    pthread_mutex_lock(&g_init_mutex);
    lame_t gfp = lame_init();
    if (gfp != NULL) {
        lame_set_in_samplerate(gfp, sampleRate);
        lame_set_num_channels(gfp, channels);
        lame_set_mode(gfp, channels == 1 ? MONO : JOINT_STEREO);
        lame_set_VBR(gfp, vbr_off);
        lame_set_brate(gfp, bitrateKbps);
        lame_set_quality(gfp, quality);
        lame_set_write_id3tag_automatic(gfp, 0);
        if (lame_init_params(gfp) < 0) {
            lame_close(gfp);
            gfp = NULL;
        }
    }
    pthread_mutex_unlock(&g_init_mutex);
    return gfp;
}

static volatile int g_cancel_epoch = 0;

static int is_cancelled(const volatile int *token, int start_epoch) {
    if (token != NULL && *token != 0) return 1;
    return g_cancel_epoch != start_epoch;
}

typedef struct {
    long long out_wait_ms;
    long long lame_ms;
    long long release_ms;
    long long in_wait_ms;
    long long in_queue_ms;
    long long extract_ms;
} PipeStats;

static long long now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long) ts.tv_sec * 1000LL + ts.tv_nsec / 1000000LL;
}

typedef struct {
    AMediaCodec *codec;
    AMediaExtractor *extractor;
    atomic_int input_done;
    atomic_int failed;
    const volatile int *cancel_token;
    int start_epoch;
    PipeStats *stats;
} InputCtx;

static void *input_thread_main(void *arg) {
    InputCtx *ctx = (InputCtx *) arg;
    while (!is_cancelled(ctx->cancel_token, ctx->start_epoch)) {
        long long tw0 = now_ms();
        ssize_t idx = AMediaCodec_dequeueInputBuffer(ctx->codec, 5000);
        ctx->stats->in_wait_ms += now_ms() - tw0;
        if (idx < 0) continue;
        size_t cap = 0;
        uint8_t *buf = AMediaCodec_getInputBuffer(ctx->codec, (size_t) idx, &cap);
        if (buf == NULL) {
            atomic_store(&ctx->failed, 1);
            break;
        }
        long long te0 = now_ms();
        ssize_t n = AMediaExtractor_readSampleData(ctx->extractor, buf, cap);
        ctx->stats->extract_ms += now_ms() - te0;
        if (n < 0) {
            AMediaCodec_queueInputBuffer(ctx->codec, (size_t) idx, 0, 0, 0,
                                         AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
            atomic_store(&ctx->input_done, 1);
            return NULL;
        }
        int64_t pts = AMediaExtractor_getSampleTime(ctx->extractor);
        long long tq0 = now_ms();
        media_status_t st = AMediaCodec_queueInputBuffer(ctx->codec, (size_t) idx, 0,
                                                         (size_t) n, pts, 0);
        ctx->stats->in_queue_ms += now_ms() - tq0;
        if (st != AMEDIA_OK) {
            LOGE("queueInputBuffer failed: %d", st);
            atomic_store(&ctx->failed, 1);
            break;
        }
        AMediaExtractor_advance(ctx->extractor);
    }
    return NULL;
}

static int write_all(int fd, const uint8_t *data, size_t len) {
    size_t off = 0;
    while (off < len) {
        ssize_t w = write(fd, data + off, len - off);
        if (w < 0) {
            if (errno == EINTR) continue;
            return 0;
        }
        off += (size_t) w;
    }
    return 1;
}

typedef struct {
    int fd;
    uint8_t *buf;
    size_t fill;
    size_t capacity;
    long long total_written;
    int ok;
} Sink;

static void sink_flush(Sink *s) {
    if (!s->ok || s->fill == 0) return;
    if (!write_all(s->fd, s->buf, s->fill)) {
        LOGE("write output failed errno=%d", errno);
        s->ok = 0;
        return;
    }
    s->total_written += (long long) s->fill;
    s->fill = 0;
}

static void sink_push(Sink *s, const uint8_t *data, size_t len) {
    if (!s->ok) return;
    if (s->fill + len > s->capacity) sink_flush(s);
    if (len > s->capacity) {
        if (!write_all(s->fd, data, len)) s->ok = 0;
        else s->total_written += (long long) len;
        return;
    }
    memcpy(s->buf + s->fill, data, len);
    s->fill += len;
}

static int clamp_bitrate(int sr, int kbps) {
    int lo, hi;
    if (sr >= 32000) { lo = 32; hi = 320; }
    else if (sr >= 16000) { lo = 8; hi = 160; }
    else { lo = 8; hi = 64; }
    if (kbps < lo) return lo;
    if (kbps > hi) return hi;
    return kbps;
}

JNIEXPORT jlong JNICALL
Java_com_example_transfer_NativeLameBridge_nativeCreateCancelToken(JNIEnv *env, jclass clazz) {
    (void) env; (void) clazz;
    volatile int *p = (volatile int *) calloc(1, sizeof(int));
    return (jlong) p;
}

JNIEXPORT void JNICALL
Java_com_example_transfer_NativeLameBridge_nativeCancelToken(JNIEnv *env, jclass clazz, jlong token) {
    (void) env; (void) clazz;
    if (token != 0L) *((volatile int *) token) = 1;
}

JNIEXPORT void JNICALL
Java_com_example_transfer_NativeLameBridge_nativeFreeCancelToken(JNIEnv *env, jclass clazz, jlong token) {
    (void) env; (void) clazz;
    if (token != 0L) free((void *) token);
}

JNIEXPORT void JNICALL
Java_com_example_transfer_NativeLameBridge_nativeCancelAllTranscodes(JNIEnv *env, jclass clazz) {
    (void) env; (void) clazz;
    g_cancel_epoch += 1;
}

/**
 * 整文件双线程转码：input pthread 负责 extractor -> MediaCodec 输入；
 * 当前线程收 PCM 并调 LAME 编码后直接批量 write 到 outputFd。
 * progressArr（int[1]）按 0..1000 写回转码千分比进度（仅整数变化时写，零 JNI 调用开销除写入外无回调）。
 */
JNIEXPORT jlongArray JNICALL
Java_com_example_transfer_NativeLameBridge_nativeTranscodeFd(
        JNIEnv *env, jclass clazz, jint inputFd, jint outputFd,
        jlong cancelToken, jint bitrateKbps, jint quality, jintArray progressArr) {
    (void) clazz;
    long long t0 = now_ms();
    PipeStats stats = {0, 0, 0, 0, 0, 0};
    jlong res[6] = {0, 0, 0, 0, 0, 0};
    int start_epoch = g_cancel_epoch;
    volatile int *tokenPtr = (volatile int *) cancelToken;
    int lastProgress = -1;
    long long durationUs = -1;

    AMediaExtractor *ex = NULL;
    AMediaFormat *fmt = NULL;
    AMediaCodec *codec = NULL;
    lame_t gfp = NULL;
    pthread_t inputThread;
    int inputThreadStarted = 0;
    Sink sink = {0};
    sink.fd = outputFd;
    sink.capacity = 256 * 1024;
    sink.buf = (uint8_t *) malloc(sink.capacity);
    sink.ok = sink.buf != NULL ? 1 : 0;
    uint8_t *mp3Buf = NULL;
    size_t mp3BufSize = 65536;
    mp3Buf = (uint8_t *) malloc(mp3BufSize);
    int16_t *floatPcm = NULL;
    size_t floatPcmCap = 0;
    int sampleRate = 0, channels = 0, pcmEncoding = 2;
    long long decodedSamples = 0;
    long long expectedSamples = -1;
    int ok = 1;

    if (sink.buf == NULL || mp3Buf == NULL) { ok = 0; goto cleanup; }
    ex = AMediaExtractor_new();
    if (ex == NULL) { ok = 0; goto cleanup; }
    struct stat st;
    off64_t fileLen = 0;
    if (fstat(inputFd, &st) == 0) fileLen = (off64_t) st.st_size;
    if (AMediaExtractor_setDataSourceFd(ex, inputFd, 0, fileLen) != AMEDIA_OK) {
        LOGE("setDataSourceFd failed");
        ok = 0; goto cleanup;
    }

    size_t trackCount = AMediaExtractor_getTrackCount(ex);
    int audioTrack = -1;
    const char *mime = NULL;
    for (size_t i = 0; i < trackCount; i++) {
        AMediaFormat *tf = AMediaExtractor_getTrackFormat(ex, i);
        const char *m = NULL;
        if (tf != NULL && AMediaFormat_getString(tf, AMEDIAFORMAT_KEY_MIME, &m) &&
                m != NULL && strncmp(m, "audio/", 6) == 0) {
            audioTrack = (int) i;
            mime = m;
            fmt = tf;
            AMediaFormat_getInt64(fmt, AMEDIAFORMAT_KEY_DURATION, &durationUs);
        } else if (tf != NULL) {
            AMediaFormat_delete(tf);
        }
        if (audioTrack >= 0) break;
    }
    if (audioTrack < 0 || fmt == NULL || mime == NULL) { ok = 0; goto cleanup; }
    AMediaExtractor_selectTrack(ex, (size_t) audioTrack);

    codec = AMediaCodec_createDecoderByType(mime);
    if (codec == NULL) { ok = 0; goto cleanup; }
    if (AMediaCodec_configure(codec, fmt, NULL, NULL, 0) != AMEDIA_OK) {
        LOGE("AMediaCodec_configure failed");
        ok = 0; goto cleanup;
    }
    AMediaFormat_delete(fmt);
    fmt = NULL;
    if (AMediaCodec_start(codec) != AMEDIA_OK) {
        LOGE("AMediaCodec_start failed");
        ok = 0; goto cleanup;
    }

    InputCtx inputCtx;
    inputCtx.codec = codec;
    inputCtx.extractor = ex;
    atomic_init(&inputCtx.input_done, 0);
    atomic_init(&inputCtx.failed, 0);
    inputCtx.cancel_token = tokenPtr;
    inputCtx.start_epoch = start_epoch;
    inputCtx.stats = &stats;
    if (pthread_create(&inputThread, NULL, input_thread_main, &inputCtx) != 0) {
        LOGE("pthread_create failed");
        ok = 0; goto cleanup;
    }
    inputThreadStarted = 1;

    int eos = 0;
    int idleAfterInput = 0;
    while (!eos && ok && !is_cancelled(tokenPtr, start_epoch)) {
        AMediaCodecBufferInfo info;
        long long to0 = now_ms();
        ssize_t idx = AMediaCodec_dequeueOutputBuffer(codec, &info, 10000);
        stats.out_wait_ms += now_ms() - to0;
        if (idx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
            AMediaFormat *ofmt = AMediaCodec_getOutputFormat(codec);
            if (ofmt == NULL || !AMediaFormat_getInt32(ofmt, AMEDIAFORMAT_KEY_SAMPLE_RATE, &sampleRate) ||
                    !AMediaFormat_getInt32(ofmt, AMEDIAFORMAT_KEY_CHANNEL_COUNT, &channels) ||
                    sampleRate <= 0 || (channels != 1 && channels != 2)) {
                LOGE("unsupported output format");
                if (ofmt != NULL) AMediaFormat_delete(ofmt);
                ok = 0;
                break;
            }
            int32_t pcmEnc = 2;
            AMediaFormat_getInt32(ofmt, "pcm-encoding", &pcmEnc);
            pcmEncoding = pcmEnc;
            AMediaFormat_delete(ofmt);
            expectedSamples = durationUs > 0 ? durationUs * sampleRate / 1000000LL : -1;
            if (gfp == NULL) {
                gfp = init_lame_serialized(sampleRate, channels, clamp_bitrate(sampleRate, bitrateKbps), quality);
                if (gfp == NULL) { ok = 0; break; }
            }
            continue;
        }
        if (idx == AMEDIACODEC_INFO_TRY_AGAIN_LATER) {
            if (atomic_load(&inputCtx.input_done)) {
                idleAfterInput++;
                if (idleAfterInput > 500) {
                    LOGE("decoder produced no EOS within 5s");
                    ok = 0;
                    break;
                }
            }
            continue;
        }
        if (idx < 0) { ok = 0; break; }
        idleAfterInput = 0;
        if (gfp == NULL) {
            AMediaCodec_releaseOutputBuffer(codec, (size_t) idx, false);
            continue;
        }

        size_t outCap = 0;
        uint8_t *outBuf = AMediaCodec_getOutputBuffer(codec, (size_t) idx, &outCap);
        if (outBuf == NULL || info.size < 0) {
            AMediaCodec_releaseOutputBuffer(codec, (size_t) idx, false);
            ok = 0;
            break;
        }
        const uint8_t *src = outBuf + info.offset;
        int bytesPerSample = (pcmEncoding == 4) ? 4 : 2;
        int samplesPerCh = info.size / (bytesPerSample * channels);
        if (samplesPerCh > 0) {
            size_t needCap = (size_t) (samplesPerCh * 5 / 4 + 7200);
            if (needCap > mp3BufSize) {
                uint8_t *nb = (uint8_t *) realloc(mp3Buf, needCap);
                if (nb == NULL) { ok = 0; AMediaCodec_releaseOutputBuffer(codec, (size_t) idx, false); break; }
                mp3Buf = nb;
                mp3BufSize = needCap;
            }
            long long tl0 = now_ms();
            int nOut = -1;
            if (pcmEncoding == 4) {
                size_t needShorts = (size_t) samplesPerCh * channels;
                if (needShorts > floatPcmCap) {
                    int16_t *nb = (int16_t *) realloc(floatPcm, needShorts * sizeof(int16_t));
                    if (nb == NULL) { ok = 0; AMediaCodec_releaseOutputBuffer(codec, (size_t) idx, false); break; }
                    floatPcm = nb;
                    floatPcmCap = needShorts;
                }
                const float *fp = (const float *) src;
                for (size_t i = 0; i < needShorts; i++) {
                    int v = (int) (fp[i] * 32767.0f);
                    if (v > 32767) v = 32767;
                    if (v < -32768) v = -32768;
                    floatPcm[i] = (int16_t) v;
                }
                nOut = (channels == 1)
                    ? lame_encode_buffer(gfp, floatPcm, floatPcm, samplesPerCh, mp3Buf, (int) mp3BufSize)
                    : lame_encode_buffer_interleaved(gfp, floatPcm, samplesPerCh, mp3Buf, (int) mp3BufSize);
            } else {
                const int16_t *sp = (const int16_t *) src;
                nOut = (channels == 1)
                    ? lame_encode_buffer(gfp, sp, sp, samplesPerCh, mp3Buf, (int) mp3BufSize)
                    : lame_encode_buffer_interleaved(gfp, (int16_t *) sp, samplesPerCh, mp3Buf, (int) mp3BufSize);
            }
            stats.lame_ms += now_ms() - tl0;
            if (nOut < 0) {
                LOGE("lame_encode failed: %d", nOut);
                ok = 0;
            } else if (nOut > 0) {
                sink_push(&sink, mp3Buf, (size_t) nOut);
                if (!sink.ok) ok = 0;
            }
            decodedSamples += samplesPerCh;
            if (progressArr != NULL && expectedSamples > 0) {
                long long permille = decodedSamples * 1000LL / expectedSamples;
                if (permille > 995) permille = 995;
                if ((int) permille > lastProgress) {
                    jint p = (jint) permille;
                    (*env)->SetIntArrayRegion(env, progressArr, 0, 1, &p);
                    lastProgress = (int) permille;
                }
            }
        }
        long long tr0 = now_ms();
        AMediaCodec_releaseOutputBuffer(codec, (size_t) idx, false);
        stats.release_ms += now_ms() - tr0;
        if (info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) eos = 1;
    }

    if (is_cancelled(tokenPtr, start_epoch) || atomic_load(&inputCtx.failed)) ok = 0;

    if (inputThreadStarted) {
        if (!ok && tokenPtr != NULL) *((volatile int *) tokenPtr) = 1;
        pthread_join(inputThread, NULL);
        inputThreadStarted = 0;
    }

    if (ok && gfp != NULL) {
        int nFlush = lame_encode_flush(gfp, mp3Buf, (int) mp3BufSize);
        if (nFlush < 0) ok = 0;
        else if (nFlush > 0) sink_push(&sink, mp3Buf, (size_t) nFlush);
        sink_flush(&sink);
        if (!sink.ok || decodedSamples <= 0) ok = 0;
    }

cleanup:
    if (inputThreadStarted) {
        if (tokenPtr != NULL) *((volatile int *) tokenPtr) = 1;
        pthread_join(inputThread, NULL);
    }
    if (codec != NULL) {
        AMediaCodec_stop(codec);
        AMediaCodec_delete(codec);
    }
    if (ex != NULL) AMediaExtractor_delete(ex);
    if (fmt != NULL) AMediaFormat_delete(fmt);
    if (gfp != NULL) lame_close(gfp);
    free(sink.buf);
    free(mp3Buf);
    free(floatPcm);

    long long elapsed = now_ms() - t0;
    res[0] = ok ? 1 : 0;
    res[1] = sampleRate;
    res[2] = channels;
    res[3] = decodedSamples;
    res[4] = ok ? sink.total_written : 0;
    res[5] = elapsed;
    LOGI("pipeline ok=%d ms=%lld outWait=%lld lame=%lld release=%lld inWait=%lld inQueue=%lld extract=%lld",
         ok, elapsed, stats.out_wait_ms, stats.lame_ms, stats.release_ms,
         stats.in_wait_ms, stats.in_queue_ms, stats.extract_ms);
    jlongArray arr = (*env)->NewLongArray(env, 6);
    if (arr != NULL) (*env)->SetLongArrayRegion(env, arr, 0, 6, res);
    return arr;
}

