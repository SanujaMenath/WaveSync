cmake_minimum_required(VERSION 3.22.1)

project(WaveSync)

add_library(
        wavesync
        SHARED
        native-lib.cpp
        DeckAudioEngine.cpp
        AudioMixerEngine.cpp
)

target_compile_features(wavesync PRIVATE cxx_std_17)

find_package(oboe REQUIRED CONFIG)

find_library(log-lib log)

target_link_libraries(
        wavesync
        oboe::oboe
        ${log-lib}
)
