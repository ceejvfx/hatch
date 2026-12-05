package com.cjd.spaceextract;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Where extracted files go. The extractor core only knows relative
 * paths; each platform provides its own sink:
 *  - desktop test: plain files under a folder
 *  - Android app: the folder the user picked (system folder picker)
 */
public interface OutputSink {

    /** Opens a stream that writes the file at the given relative path,
     *  creating any folders it needs. Overwrites an existing file. */
    OutputStream open(String relativePath) throws IOException;

    /** Creates the folder at the given relative path (and its parents). */
    void makeDirs(String relativePath) throws IOException;

    /** Removes a file that failed its check, so nothing half-written stays. */
    void delete(String relativePath) throws IOException;
}
