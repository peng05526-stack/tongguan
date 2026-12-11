# SPDX-FileCopyrightText: 2015 - 2024 Rime community
#
# SPDX-License-Identifier: GPL-3.0-or-later

# 语枢 fork：原版这里用的是相对路径，而 CMake 的当前目录不是源码目录，
# 会导致每次都重新下载 Boost。改成以 CMAKE_SOURCE_DIR 为基准。
set(BOOST_VERSION 1.92.0)
set(BOOST_ARCHIVE "${CMAKE_SOURCE_DIR}/boost-${BOOST_VERSION}.tar.xz")

if(NOT EXISTS "${BOOST_ARCHIVE}")
  message(STATUS "Downloading Boost ${BOOST_VERSION} ......")
  file(
    DOWNLOAD
    "https://github.com/boostorg/boost/releases/download/boost-${BOOST_VERSION}/boost-${BOOST_VERSION}-cmake.tar.xz"
    "${BOOST_ARCHIVE}"
    EXPECTED_HASH
      SHA256=9bed76128d4e46755dbe818487788c6fceb6f72b378f4daa49b7e1e600d9088d
    SHOW_PROGRESS)

  message(STATUS "Remove older version Boost")
  file(REMOVE_RECURSE "${CMAKE_SOURCE_DIR}/boost")
endif()

if(NOT EXISTS "${CMAKE_SOURCE_DIR}/boost/CMakeLists.txt")
  message(STATUS "Extracting Boost ${BOOST_VERSION} ......")
  file(ARCHIVE_EXTRACT INPUT "${BOOST_ARCHIVE}" DESTINATION ${CMAKE_SOURCE_DIR})
  file(RENAME "${CMAKE_SOURCE_DIR}/boost-${BOOST_VERSION}" "${CMAKE_SOURCE_DIR}/boost")
endif()

set(BOOST_INCLUDE_LIBRARIES
    algorithm
    crc
    dll
    interprocess
    preprocessor
    range
    regex
    scope_exit
    signals2
    utility
    uuid
    vmd)

add_subdirectory(boost EXCLUDE_FROM_ALL)
