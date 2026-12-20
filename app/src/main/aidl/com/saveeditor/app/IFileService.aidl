package com.saveeditor.app;

import android.os.ParcelFileDescriptor;

// Runs inside the Shizuku shell process, so it can reach /sdcard/Android/data.
interface IFileService {
    // Transaction id 16777114 is reserved by Shizuku for destroy().
    void destroy() = 16777114;

    // Entries of a folder: "d|name" for folders, "f|size|name" for files.
    String[] list(String path) = 1;

    // mode 0 = read, mode 1 = write (create + truncate). Returns null on failure.
    ParcelFileDescriptor open(String path, int mode) = 2;

    boolean copy(String src, String dst) = 3;

    boolean exists(String path) = 4;
}
