cmake_minimum_required(VERSION 3.22.1)

project(lucenusb C CXX)

# libusb is fetched the same way tsrossa does it: it has no CMake build of its own, so the
# needed sources are listed below.
include(FetchContent)
FetchContent_Declare(
        libusb
        GIT_REPOSITORY https://github.com/libusb/libusb.git
        GIT_TAG v1.0.30
)
FetchContent_MakeAvailable(libusb)

execute_process(
        COMMAND sh ${libusb_SOURCE_DIR}/build-aux/gen-describe.sh ${libusb_SOURCE_DIR} ${libusb_SOURCE_DIR}/libusb/version_describe.h
        WORKING_DIRECTORY ${libusb_SOURCE_DIR}
)

add_library(
        lucenusb
        SHARED
        usb_dac.cpp
        ${libusb_SOURCE_DIR}/libusb/core.c
        ${libusb_SOURCE_DIR}/libusb/descriptor.c
        ${libusb_SOURCE_DIR}/libusb/hotplug.c
        ${libusb_SOURCE_DIR}/libusb/io.c
        ${libusb_SOURCE_DIR}/libusb/sync.c
        ${libusb_SOURCE_DIR}/libusb/strerror.c
        ${libusb_SOURCE_DIR}/libusb/os/linux_usbfs.c
        ${libusb_SOURCE_DIR}/libusb/os/events_posix.c
        ${libusb_SOURCE_DIR}/libusb/os/threads_posix.c
        ${libusb_SOURCE_DIR}/libusb/os/linux_netlink.c
)

find_library(log-lib log)

target_include_directories(lucenusb PRIVATE
        ${libusb_SOURCE_DIR}/android
        ${libusb_SOURCE_DIR}/libusb
        ${libusb_SOURCE_DIR}/libusb/os
)

target_compile_definitions(lucenusb PRIVATE -D_GNU_SOURCE=1)
target_compile_options(lucenusb PRIVATE -O2 -fvisibility=hidden -pthread)
set_target_properties(lucenusb PROPERTIES CXX_STANDARD 17 CXX_STANDARD_REQUIRED ON)

target_link_libraries(lucenusb ${log-lib})
