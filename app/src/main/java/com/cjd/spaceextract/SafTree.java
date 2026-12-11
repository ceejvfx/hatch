package com.cjd.spaceextract;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.IOException;

/**
 * Small helper for working inside a folder the user picked with the
 * system folder picker (ACTION_OPEN_DOCUMENT_TREE), using only the
 * framework DocumentsContract APIs.
 *
 * Android-only.
 */
public class SafTree {

    private final ContentResolver resolver;
    private final Uri treeUri;
    private final String treeDocId;

    public SafTree(ContentResolver resolver, Uri treeUri) {
        this.resolver = resolver;
        this.treeUri = treeUri;
        this.treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
    }

    public Uri treeUri() {
        return treeUri;
    }

    public Uri rootDocumentUri() {
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId);
    }

    public String rootDocumentId() {
        return treeDocId;
    }

    private Uri docUri(String docId) {
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
    }

    /** Finds a direct child by display name. Returns its document id, or null. */
    public String findChild(String parentDocId, String name) throws IOException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
        try (Cursor c = resolver.query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            if (c == null) throw new IOException("Could not read the chosen folder.");
            while (c.moveToNext()) {
                if (name.equals(c.getString(1))) {
                    return c.getString(0);
                }
            }
        }
        return null;
    }

    /** Finds or creates a sub-folder. Returns its document id. */
    public String ensureDir(String parentDocId, String name) throws IOException {
        String existing = findChild(parentDocId, name);
        if (existing != null) return existing;
        Uri created = DocumentsContract.createDocument(resolver, docUri(parentDocId),
                DocumentsContract.Document.MIME_TYPE_DIR, name);
        if (created == null) throw new IOException("Could not create folder: " + name);
        return DocumentsContract.getDocumentId(created);
    }

    /** Walks/creates a chain of folders starting at the tree root. Returns the final document id. */
    public String ensurePath(String... segments) throws IOException {
        String current = treeDocId;
        for (String seg : segments) {
            if (seg == null || seg.isEmpty()) continue;
            current = ensureDir(current, seg);
        }
        return current;
    }

    /** Creates (or replaces) a file and returns its document Uri. */
    public Uri createFile(String parentDocId, String name) throws IOException {
        String existing = findChild(parentDocId, name);
        if (existing != null) {
            DocumentsContract.deleteDocument(resolver, docUri(existing));
        }
        Uri created = DocumentsContract.createDocument(resolver, docUri(parentDocId),
                "application/octet-stream", name);
        if (created == null) throw new IOException("Could not create file: " + name);
        return created;
    }

    /** Deletes a direct child by name, if present. */
    public void deleteChild(String parentDocId, String name) throws IOException {
        String existing = findChild(parentDocId, name);
        if (existing != null) {
            DocumentsContract.deleteDocument(resolver, docUri(existing));
        }
    }

    /** Display name of a document (used for friendly folder labels). */
    public String displayName(String docId) {
        try (Cursor c = resolver.query(docUri(docId),
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                return c.getString(0);
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
