cmake_minimum_required(VERSION 3.22.1)
project(lame_bridge C)

set(LAME_DIR ${CMAKE_CURRENT_SOURCE_DIR}/lame)

set(LAME_SOURCES
    ${LAME_DIR}/libmp3lame/VbrTag.c
    ${LAME_DIR}/libmp3lame/bitstream.c
    ${LAME_DIR}/libmp3lame/encoder.c
    ${LAME_DIR}/libmp3lame/fft.c
    ${LAME_DIR}/libmp3lame/gain_analysis.c
    ${LAME_DIR}/libmp3lame/id3tag.c
    ${LAME_DIR}/libmp3lame/lame.c
    ${LAME_DIR}/libmp3lame/newmdct.c
    ${LAME_DIR}/libmp3lame/presets.c
    ${LAME_DIR}/libmp3lame/psymodel.c
    ${LAME_DIR}/libmp3lame/quantize.c
    ${LAME_DIR}/libmp3lame/quantize_pvt.c
    ${LAME_DIR}/libmp3lame/reservoir.c
    ${LAME_DIR}/libmp3lame/set_get.c
    ${LAME_DIR}/libmp3lame/tables.c
    ${LAME_DIR}/libmp3lame/takehiro.c
    ${LAME_DIR}/libmp3lame/util.c
    ${LAME_DIR}/libmp3lame/vbrquantize.c
    ${LAME_DIR}/libmp3lame/version.c
)

add_library(lame_bridge SHARED ${LAME_SOURCES} lame_bridge.c lame_pipeline.c)

target_include_directories(lame_bridge PRIVATE
    ${LAME_DIR}
    ${LAME_DIR}/include
    ${LAME_DIR}/libmp3lame
)

target_compile_definitions(lame_bridge PRIVATE HAVE_CONFIG_H LAME_LIBRARY_BUILD)

target_compile_options(lame_bridge PRIVATE -O3 -fno-strict-aliasing -Wno-unused-function)

target_link_libraries(lame_bridge PRIVATE log m mediandk)
