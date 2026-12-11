package com.cjd.spaceextract;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Serves the update file the app downloaded to the system
 * installer. This is the one small job a library FileProvider
 * usually does; writing it directly keeps the app free of
 * libraries. It only ever serves files from the app's own "apks"
 * download folder, and it is not exported — the installer
 * receives a read grant for one file at a time. (Same pattern as
 * the ZiiJhay Hub's provider, written for this app.)
 */
public class ApkProvider extends ContentProvider {

    static final String AUTHORITY_SUFFIX = ".apkprovider";
    static final String DIR_NAME = "apks";

    public static File downloadDir(android.content.Context ctx) {
        File dir = new File(ctx.getCacheDir(), DIR_NAME);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static Uri uriFor(android.content.Context ctx, File file) {
        return new Uri.Builder()
                .scheme("content")
                .authority(ctx.getPackageName() + AUTHORITY_SUFFIX)
                .appendPath(file.getName())
                .build();
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (getContext() == null) throw new FileNotFoundException("No context");
        String name = uri.getLastPathSegment();
        if (name == null || name.contains("/") || name.contains("..")) {
            throw new FileNotFoundException("Bad file name");
        }
        File file = new File(downloadDir(getContext()), name);
        if (!file.isFile()) throw new FileNotFoundException(name);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
