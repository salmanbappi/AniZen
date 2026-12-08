cmake_minimum_required(VERSION 3.22.1)
project(anizen_discord_social LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(discord_partner_sdk REQUIRED CONFIG)

add_library(anizen_discord_social SHARED
    discord_social_bridge.cpp
)

target_link_libraries(anizen_discord_social
    discord_partner_sdk::discord_partner_sdk
    android
    log
)
