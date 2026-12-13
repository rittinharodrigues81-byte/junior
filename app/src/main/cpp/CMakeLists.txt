cmake_minimum_required(VERSION 3.22.1)
project(bongodiscord LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Biblioteca do Discord Social SDK (pré-compilada; o APK a leva de src/main/jniLibs/<abi>)
add_library(discord_partner_sdk SHARED IMPORTED)
set_target_properties(discord_partner_sdk PROPERTIES
    IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libdiscord_partner_sdk.so)

# Ponte JNI mínima (login, conexão e presença)
add_library(bongodiscord SHARED bongodiscord.cpp)
target_include_directories(bongodiscord PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/discord/include)
target_compile_options(bongodiscord PRIVATE -Os -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(bongodiscord PRIVATE -Wl,--gc-sections)
target_link_libraries(bongodiscord discord_partner_sdk log)
