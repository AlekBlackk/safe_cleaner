package ru.safeclean.storage;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;

/** Lives in the independently installed test process. All responses are synthetic. */
public final class InventoryFixtureProvider extends ContentProvider {
    @Override public boolean onCreate() {
        return true;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        String id = DocumentsContract.getDocumentId(uri);
        MatrixCursor cursor = new MatrixCursor(projection);
        if ("children".equals(uri.getLastPathSegment())) {
            if (!"root".equals(id)) {
                cursor.close();
                throw new IllegalStateException("Synthetic nested provider failure");
            }
            for (String child : new String[] {"nested", "loading.txt", "readable.txt"}) {
                cursor.addRow(new Object[] {child});
            }
            return cursor;
        }
        switch (id) {
            case "loading.txt":
                Bundle extras = new Bundle();
                extras.putBoolean(DocumentsContract.EXTRA_LOADING, true);
                cursor.setExtras(extras);
                break;
            case "root":
            case "nested":
                cursor.addRow(new Object[] {id, id, DocumentsContract.Document.MIME_TYPE_DIR, null, null, 0});
                break;
            case "readable.txt":
                cursor.addRow(new Object[] {id, id, "text/plain", 10, 1000, 0});
                break;
            default:
                cursor.close();
                throw new IllegalArgumentException("Unexpected synthetic document");
        }
        return cursor;
    }

    @Override public String getType(Uri uri) {
        return null;
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
