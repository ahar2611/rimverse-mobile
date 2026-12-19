package com.rimdroid;

import android.content.ContentResolver;
import android.net.Uri;

import java.io.FileNotFoundException;
import java.io.OutputStream;

/** Writing to a file the user picked (Storage Access Framework). */
public final class UriFiles {
    private UriFiles() {}

    /**
     * Opens {@code uri} to REPLACE its contents. Since Android 10 the default mode "w" does not
     * truncate, so writing a shorter file over an existing one leaves the old file's last bytes
     * at the end (Dec 19). "wt" truncates; a provider that refuses "wt" gets plain "w".
     */
    public static OutputStream openReplace(ContentResolver cr, Uri uri) throws FileNotFoundException {
        try {
            return cr.openOutputStream(uri, "wt");
        } catch (IllegalArgumentException | UnsupportedOperationException | FileNotFoundException e) {
            return cr.openOutputStream(uri, "w");
        }
    }
}
