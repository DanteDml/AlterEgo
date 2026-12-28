cmake_minimum_required(VERSION 3.22.1)
project(denoise C)
set(R rnnoise/src)
add_library(denoise SHARED denoise_jni.c ${R}/denoise.c ${R}/rnn.c ${R}/rnn_data.c ${R}/rnn_reader.c
        ${R}/pitch.c ${R}/kiss_fft.c ${R}/celt_lpc.c)
target_include_directories(denoise PRIVATE rnnoise/include ${R})
# El filtro trabaja en tiempo real: siempre optimizado, también en compilaciones de prueba
target_compile_options(denoise PRIVATE -O3)
target_link_libraries(denoise m)
