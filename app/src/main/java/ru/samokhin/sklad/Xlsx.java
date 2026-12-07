package ru.samokhin.sklad;

import android.util.Log;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Минимальный читатель .xlsx: zip + несколько XML. Библиотеки не нужны,
 * поэтому APK остаётся маленьким, а разбор идёт целиком на устройстве.
 *
 * Читает: xl/sharedStrings.xml, xl/workbook.xml, xl/_rels/workbook.xml.rels,
 * xl/worksheets/sheetN.xml. Формулы не вычисляет — берёт сохранённые значения <v>.
 */
public final class Xlsx {

    private static final String TAG = "Xlsx";

    public static final class Sheet {
        public final String name;
        public final List<List<String>> rows;

        Sheet(String name, List<List<String>> rows) {
            this.name = name;
            this.rows = rows;
        }
    }

    private Xlsx() {
    }

    public static List<Sheet> read(File file) throws Exception {
        List<Sheet> out = new ArrayList<>();
        try (ZipFile zip = new ZipFile(file)) {
            List<String> shared = readSharedStrings(zip);
            Map<String, String> rels = readRels(zip);
            for (String[] sheet : readWorkbook(zip)) {
                String target = rels.get(sheet[1]);
                if (target == null) {
                    continue;
                }
                if (target.startsWith("/")) {
                    target = target.substring(1);
                } else if (!target.startsWith("xl/")) {
                    target = "xl/" + target;
                }
                ZipEntry entry = zip.getEntry(target);
                if (entry == null) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    out.add(new Sheet(sheet[0], readSheet(in, shared)));
                }
            }
        }
        Log.i(TAG, "листов прочитано: " + out.size());
        return out;
    }

    private static List<String> readSharedStrings(ZipFile zip) throws Exception {
        ZipEntry entry = zip.getEntry("xl/sharedStrings.xml");
        if (entry == null) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>();
        try (InputStream in = zip.getInputStream(entry)) {
            XmlPullParser p = parser(in);
            StringBuilder current = null;
            int event;
            while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    if ("si".equals(p.getName())) {
                        current = new StringBuilder();
                    } else if ("t".equals(p.getName()) && current != null) {
                        current.append(p.nextText());
                    }
                } else if (event == XmlPullParser.END_TAG && "si".equals(p.getName())) {
                    out.add(current == null ? "" : current.toString());
                    current = null;
                }
            }
        }
        return out;
    }

    /** [[имя листа, r:id], ...] */
    private static List<String[]> readWorkbook(ZipFile zip) throws Exception {
        List<String[]> out = new ArrayList<>();
        ZipEntry entry = zip.getEntry("xl/workbook.xml");
        if (entry == null) {
            throw new IllegalStateException("это не .xlsx (нет xl/workbook.xml)");
        }
        try (InputStream in = zip.getInputStream(entry)) {
            XmlPullParser p = parser(in);
            int event;
            while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && "sheet".equals(p.getName())) {
                    String name = p.getAttributeValue(null, "name");
                    String rid = null;
                    for (int i = 0; i < p.getAttributeCount(); i++) {
                        // В non-namespace режиме имя приходит как "r:id".
                        String an = p.getAttributeName(i);
                        if (an != null && ("id".equalsIgnoreCase(an)
                                || an.toLowerCase().endsWith(":id"))) {
                            rid = p.getAttributeValue(i);
                        }
                    }
                    if (name != null && rid != null) {
                        out.add(new String[]{name, rid});
                    }
                }
            }
        }
        return out;
    }

    private static Map<String, String> readRels(ZipFile zip) throws Exception {
        Map<String, String> out = new HashMap<>();
        ZipEntry entry = zip.getEntry("xl/_rels/workbook.xml.rels");
        if (entry == null) {
            return out;
        }
        try (InputStream in = zip.getInputStream(entry)) {
            XmlPullParser p = parser(in);
            int event;
            while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && "Relationship".equals(p.getName())) {
                    String id = p.getAttributeValue(null, "Id");
                    String target = p.getAttributeValue(null, "Target");
                    if (id != null && target != null) {
                        out.put(id, target);
                    }
                }
            }
        }
        return out;
    }

    private static List<List<String>> readSheet(InputStream in, List<String> shared) throws Exception {
        List<List<String>> rows = new ArrayList<>();
        XmlPullParser p = parser(in);
        List<String> row = null;
        int event;
        String cellType = null;
        int cellCol = -1;
        StringBuilder value = null;
        while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String name = p.getName();
                if ("row".equals(name)) {
                    row = new ArrayList<>();
                } else if ("c".equals(name) && row != null) {
                    cellType = p.getAttributeValue(null, "t");
                    cellCol = columnOf(p.getAttributeValue(null, "r"));
                    value = new StringBuilder();
                } else if ("v".equals(name) && value != null) {
                    value.append(p.nextText());
                } else if ("t".equals(name) && value != null) {
                    // inlineStr: <is><t>текст</t></is>
                    value.append(p.nextText());
                }
            } else if (event == XmlPullParser.END_TAG) {
                String name = p.getName();
                if ("c".equals(name) && row != null) {
                    String text = value == null ? "" : value.toString().trim();
                    if ("s".equals(cellType)) {
                        try {
                            int idx = Integer.parseInt(text);
                            if (idx >= 0 && idx < shared.size()) {
                                text = shared.get(idx);
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    int col = cellCol >= 0 ? cellCol : row.size();
                    while (row.size() <= col) {
                        row.add("");
                    }
                    row.set(col, text);
                    value = null;
                    cellType = null;
                    cellCol = -1;
                } else if ("row".equals(name) && row != null) {
                    boolean empty = true;
                    for (String s : row) {
                        if (s != null && !s.trim().isEmpty()) {
                            empty = false;
                            break;
                        }
                    }
                    if (!empty) {
                        rows.add(row);
                    }
                    row = null;
                }
            }
        }
        return rows;
    }

    private static int columnOf(String ref) {
        if (ref == null) {
            return -1;
        }
        int col = 0;
        int i = 0;
        while (i < ref.length()) {
            char c = Character.toUpperCase(ref.charAt(i));
            if (c < 'A' || c > 'Z') {
                break;
            }
            col = col * 26 + (c - 'A' + 1);
            i++;
        }
        return col - 1;
    }

    private static XmlPullParser parser(InputStream in) throws Exception {
        XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
        factory.setNamespaceAware(false);
        XmlPullParser p = factory.newPullParser();
        p.setInput(in, null);
        return p;
    }

    /** Нормализовать текст ячейки: убрать неразрывные пробелы, лишние пробелы. */
    static String clean(String s) {
        if (s == null) {
            return "";
        }
        return s.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
    }

    static boolean isNumber(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        String v = s.replace("\u00A0", "").replace(" ", "").replace(',', '.');
        if (v.isEmpty()) {
            return false;
        }
        try {
            Double.parseDouble(v);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static double numberOf(String s) {
        String v = clean(s).replace("\u00A0", "").replace(" ", "").replace(',', '.');
        v = v.replaceAll("[^0-9.\\-]", "");
        try {
            return Double.parseDouble(v);
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    static String lower(String s) {
        return clean(s).toLowerCase(Locale.ROOT);
    }
}
