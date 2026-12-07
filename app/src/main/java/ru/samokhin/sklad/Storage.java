package ru.samokhin.sklad;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Доступ к выгрузке из SAP в папке «Загрузки».
 *
 * Пользователь один раз выбирает папку (SAF, ACTION_OPEN_DOCUMENT_TREE), дальше
 * приложение само находит в ней самый свежий .xlsx — новые выгрузки подхватываются
 * без выбора файла. Копия кладётся в filesDir, чтобы Excel-парсер работал с обычным
 * файлом, а не с content:// потоком.
 */
public final class Storage {

    private static final String TAG = "Storage";
    private static final String PREFS = "sklad";
    static final String KEY_TREE = "tree_uri";
    static final String KEY_NAME = "file_name";
    static final String KEY_SIZE = "file_size";
    static final String KEY_MTIME = "file_mtime";
    static final String KEY_LOADED = "loaded_at";
    static final String KEY_SHEETS = "sheets";
    static final String KEY_ITEMS = "items";
    static final String KEY_SKIPPED = "skipped";
    static final String KEY_ERROR = "last_error";

    public static final String COPY_NAME = "sap.xlsx";

    private Storage() {
    }

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String treeUri(Context ctx) {
        return prefs(ctx).getString(KEY_TREE, "");
    }

    /** Сохранить выбор папки с постоянным доступом. */
    public static void saveTree(Context ctx, Intent data) {
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            ctx.getContentResolver().takePersistableUriPermission(uri, flags);
        } catch (Exception e) {
            Log.w(TAG, "постоянный доступ к папке не выдан: " + e);
        }
        prefs(ctx).edit().putString(KEY_TREE, uri.toString()).apply();
    }

    public static final class Found {
        public final Uri uri;
        public final String name;
        public final long size;
        public final long modified;

        Found(Uri uri, String name, long size, long modified) {
            this.uri = uri;
            this.name = name;
            this.size = size;
            this.modified = modified;
        }
    }

    /** Найти самый свежий .xlsx в выбранной папке. null — нет папки или файлов. */
    public static Found latest(Context ctx) {
        String tree = treeUri(ctx);
        if (tree.isEmpty()) {
            return null;
        }
        Uri treeUri;
        try {
            treeUri = Uri.parse(tree);
        } catch (Exception e) {
            return null;
        }
        ContentResolver cr = ctx.getContentResolver();
        String docId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
        Found best = null;
        Cursor c = null;
        try {
            c = cr.query(children, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
            }, null, null, null);
            if (c == null) {
                return null;
            }
            while (c.moveToNext()) {
                String id = c.getString(0);
                String name = c.getString(1);
                long mtime = c.isNull(2) ? 0 : c.getLong(2);
                long size = c.isNull(3) ? 0 : c.getLong(3);
                String mime = c.getString(4);
                if (name == null) {
                    continue;
                }
                String lower = name.toLowerCase();
                if (!lower.endsWith(".xlsx") && !lower.endsWith(".xls")) {
                    continue;
                }
                if (name.startsWith("~$")) {
                    continue; // временный файл открытого Excel
                }
                if (mime != null && mime.contains("directory")) {
                    continue;
                }
                if (best == null || mtime > best.modified
                        || (mtime == best.modified && size > best.size)) {
                    best = new Found(
                            DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                            name, size, mtime);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "не удалось прочитать папку: " + e);
            return null;
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return best;
    }

    /** Скопировать файл из content:// в filesDir/sap.xlsx. */
    public static File copy(Context ctx, Found found) throws Exception {
        File out = new File(ctx.getFilesDir(), COPY_NAME);
        File tmp = new File(ctx.getFilesDir(), COPY_NAME + ".tmp");
        InputStream in = ctx.getContentResolver().openInputStream(found.uri);
        if (in == null) {
            throw new IllegalStateException("файл недоступен: " + found.name);
        }
        try (InputStream is = in; OutputStream os = new FileOutputStream(tmp)) {
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = is.read(buf)) > 0) {
                os.write(buf, 0, n);
            }
        }
        if (!tmp.renameTo(out)) {
            // На случай старой копии: перезапись через поток.
            try (InputStream is = new java.io.FileInputStream(tmp);
                 OutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[128 * 1024];
                int n;
                while ((n = is.read(buf)) > 0) {
                    os.write(buf, 0, n);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        return out;
    }

    public static boolean hasLocalCopy(Context ctx) {
        return new File(ctx.getFilesDir(), COPY_NAME).exists();
    }
}
