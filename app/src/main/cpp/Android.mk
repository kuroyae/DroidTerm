LOCAL_PATH:= $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := libtermux-bootstrap
LOCAL_SRC_FILES := termux-bootstrap-zip.S termux-bootstrap.c
include $(BUILD_SHARED_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE := droidterm-backup
LOCAL_SRC_FILES := backup-zstd.cpp
LOCAL_CPPFLAGS := -std=c++17 -Wall -Wextra -Werror -O2
LOCAL_LDLIBS := -ldl
include $(BUILD_SHARED_LIBRARY)
