package ru.samokhin.sklad;

import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Индекс склада: номер (SR12345 / CR1234567) → количество штук и лист (ящик).
 *
 * Файл — выгрузка из SAP в Excel, на каждом листе (ящике) таблица
 * «номер | количество». Колонки определяются эвристикой: номер — по форме
 * значения (буквы + цифры), количество — по заголовку («кол-во», «шт»)
 * или по первому числовому столбцу справа от номера.
 */
public final class Inventory {

    private static final String TAG = "Inventory";

    /** Код в таблице: нормализованный вид SR12345, с цифрами и префиксом. */
    public static final class Item {
        public final String code;      // SR12345
        public final String prefix;    // SR
        public final String digits;    // 12345
        public final double qty;
        public final String sheet;     // вкладка файла
        public final String name;      // имя материала
        public final String bin;       // ящик: последние 4 символа имени материала
        public final int row;          // строка в листе (1-based)

        Item(String code, String prefix, String digits, double qty, String sheet,
             String name, String bin, int row) {
            this.code = code;
            this.prefix = prefix;
            this.digits = digits;
            this.qty = qty;
            this.sheet = sheet;
            this.name = name;
            this.bin = bin;
            this.row = row;
        }
    }

    public final List<Item> items = new ArrayList<>();
    public final Map<String, List<Item>> byDigits = new HashMap<>();
    public final Map<String, List<Item>> byCode = new HashMap<>();
    public String fileName = "";
    public long fileSize;
    public long fileModified;
    public long loadedAt;
    public int sheets;
    public int skippedSheets;

    /** Что нашлось по запросу. */
    public static final class Hit {
        public final List<Item> items;
        public final double total;
        public final List<String> notes;

        Hit(List<Item> items, double total, List<String> notes) {
            this.items = items;
            this.total = total;
            this.notes = notes;
        }
    }

    // Номер: SR12345, CR1234567, «sr 12345», «SR-12345».
    private static final Pattern CODE_WITH_PREFIX = Pattern.compile(
            "^([A-Za-zА-Яа-я]{1,4})[\\s\\-_.]*?(\\d{3,10})$");
    // Номер без префикса: просто число 4..10 знаков.
    private static final Pattern CODE_DIGITS = Pattern.compile("^\\d{3,10}$");

    public int itemCount() {
        return items.size();
    }

    public static Inventory load(File xlsx, String displayName) throws Exception {
        List<Xlsx.Sheet> sheets = Xlsx.read(xlsx);
        Inventory inv = new Inventory();
        inv.fileName = displayName;
        inv.fileSize = xlsx.length();
        inv.fileModified = xlsx.lastModified();
        inv.loadedAt = System.currentTimeMillis();
        inv.sheets = sheets.size();
        for (Xlsx.Sheet sheet : sheets) {
            if (!inv.parseSheet(sheet)) {
                inv.skippedSheets++;
            }
        }
        inv.buildIndex();
        Log.i(TAG, "позиций: " + inv.items.size() + ", листов: " + sheets.size()
                + ", пропущено: " + inv.skippedSheets);
        return inv;
    }

    /** Разобрать лист. false — не нашли колонок номера/количества. */
    private boolean parseSheet(Xlsx.Sheet sheet) {
        List<List<String>> rows = sheet.rows;
        if (rows.isEmpty()) {
            return false;
        }
        int sample = Math.min(rows.size(), 400);
        int cols = 0;
        for (int i = 0; i < sample; i++) {
            cols = Math.max(cols, rows.get(i).size());
        }
        if (cols == 0) {
            return false;
        }

        int codeCol = -1;
        double best = 0;
        for (int c = 0; c < cols; c++) {
            int filled = 0;
            int matched = 0;
            for (int r = 0; r < sample; r++) {
                List<String> row = rows.get(r);
                String v = c < row.size() ? Xlsx.clean(row.get(c)) : "";
                if (v.isEmpty()) {
                    continue;
                }
                filled++;
                if (parseCode(v) != null) {
                    matched++;
                }
            }
            if (filled < 3) {
                continue;
            }
            double score = matched / (double) filled;
            if (matched >= 3 && score > best) {
                best = score;
                codeCol = c;
            }
        }
        if (codeCol < 0 || best < 0.25) {
            return false;
        }

        int qtyCol = findQtyColumn(rows, sample, cols, codeCol);
        int nameCol = findNameColumn(rows, sample, cols, codeCol, qtyCol);

        // Строка шапки: до первой строки с номером — не данные.
        int firstData = 0;
        for (int r = 0; r < sample; r++) {
            List<String> row = rows.get(r);
            String v = codeCol < row.size() ? Xlsx.clean(row.get(codeCol)) : "";
            if (parseCode(v) != null) {
                firstData = r;
                break;
            }
        }

        for (int r = firstData; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            String raw = codeCol < row.size() ? Xlsx.clean(row.get(codeCol)) : "";
            String[] code = parseCode(raw);
            if (code == null) {
                continue;
            }
            double qty = 0;
            boolean hasQty = false;
            if (qtyCol >= 0 && qtyCol < row.size()) {
                String qv = Xlsx.clean(row.get(qtyCol));
                if (!qv.isEmpty() && Xlsx.isNumber(qv)) {
                    qty = Xlsx.numberOf(qv);
                    hasQty = true;
                }
            }
            if (!hasQty) {
                // Количества нет: пробуем соседние числовые ячейки справа.
                for (int c = codeCol + 1; c < row.size(); c++) {
                    String qv = Xlsx.clean(row.get(c));
                    if (Xlsx.isNumber(qv)) {
                        qty = Xlsx.numberOf(qv);
                        hasQty = true;
                        break;
                    }
                }
            }
            if (!hasQty) {
                continue;
            }
            String name = nameCol >= 0 && nameCol < row.size()
                    ? Xlsx.clean(row.get(nameCol)) : "";
            String bin = extractBin(name);
            items.add(new Item(code[0], code[1], code[2], qty, sheet.name,
                    name, bin, r + 1));
        }
        return true;
    }

    /**
     * Колонка имени материала: по заголовку («наименование», «материал», ...),
     * иначе — самая «текстовая» колонка с длинными значениями.
     */
    private static int findNameColumn(List<List<String>> rows, int sample, int cols,
                                      int codeCol, int qtyCol) {
        Pattern head = Pattern.compile(
                "(?i)наимен|материал|описан|назван|name|text|текст|позиц");
        for (int r = 0; r < Math.min(sample, 30); r++) {
            List<String> row = rows.get(r);
            for (int c = 0; c < row.size() && c < cols; c++) {
                if (c == codeCol || c == qtyCol) {
                    continue;
                }
                String v = Xlsx.clean(row.get(c));
                if (v.isEmpty() || v.length() > 40 || parseCode(v) != null) {
                    continue;
                }
                if (head.matcher(v).find()) {
                    return c;
                }
            }
        }
        // Без заголовка: колонка, где значения длинные и не числа.
        int bestCol = -1;
        double bestScore = 0;
        for (int c = 0; c < cols; c++) {
            if (c == codeCol || c == qtyCol) {
                continue;
            }
            int filled = 0;
            int textual = 0;
            int totalLen = 0;
            for (int r = 0; r < sample; r++) {
                List<String> row = rows.get(r);
                String v = c < row.size() ? Xlsx.clean(row.get(c)) : "";
                if (v.isEmpty() || Xlsx.isNumber(v) || parseCode(v) != null) {
                    continue;
                }
                filled++;
                totalLen += v.length();
                if (v.length() >= 5) {
                    textual++;
                }
            }
            if (filled < 3) {
                continue;
            }
            double avg = totalLen / (double) filled;
            double score = textual / (double) filled + Math.min(avg, 30) / 60.0;
            if (avg >= 6 && score > bestScore) {
                bestScore = score;
                bestCol = c;
            }
        }
        return bestCol;
    }

    /**
     * Место хранения зашито в имени материала последними четырьмя символами:
     * «кабель ВВГ 3х2.5 1B4» → «1B4», где 1 — стеллаж, B — полка, 4 — ящик.
     */
    static String extractBin(String name) {
        if (name == null) {
            return "";
        }
        String s = name.replace('\u00A0', ' ').trim();
        if (s.isEmpty()) {
            return "";
        }
        int len = s.length();
        int from = Math.max(0, len - 4);
        String tail = s.substring(from).trim();
        // «... 01B4»: если последние четыре символа начинаются с пробела,
        // остаётся трёхзначный код — это и есть ящик.
        return tail.toUpperCase(Locale.ROOT);
    }

    private static int findQtyColumn(List<List<String>> rows, int sample, int cols, int codeCol) {
        // 1. По заголовку: сначала точные слова, потом «шт» (иначе «штрихкод»
        //    выигрывает у настоящей колонки количества).
        Pattern exact = Pattern.compile("(?i)колич|кол-во|кол\\.|кол\\s|qty|остат|налич");
        Pattern loose = Pattern.compile("(?i)шт");
        for (Pattern head : new Pattern[]{exact, loose}) {
            for (int r = 0; r < Math.min(sample, 30); r++) {
                List<String> row = rows.get(r);
                for (int c = 0; c < row.size() && c < cols; c++) {
                    String v = Xlsx.clean(row.get(c));
                    if (v.isEmpty() || parseCode(v) != null) {
                        continue;
                    }
                    if (head.matcher(v).find()) {
                        return c;
                    }
                }
            }
        }
        // 2. Иначе — первый числовой столбец справа от номера.
        for (int c = codeCol + 1; c < cols; c++) {
            int numeric = 0;
            int filled = 0;
            for (int r = 0; r < sample; r++) {
                List<String> row = rows.get(r);
                String v = c < row.size() ? Xlsx.clean(row.get(c)) : "";
                if (v.isEmpty()) {
                    continue;
                }
                filled++;
                if (Xlsx.isNumber(v)) {
                    numeric++;
                }
            }
            if (filled >= 3 && numeric >= filled * 0.6) {
                return c;
            }
        }
        return -1;
    }

    /** «SR 12345» → ["SR12345","SR","12345"]; «12345» → ["12345","","12345"]. */
    static String[] parseCode(String raw) {
        String v = Xlsx.clean(raw).replace('\u00A0', ' ');
        if (v.isEmpty() || v.length() > 30) {
            return null;
        }
        Matcher m = CODE_WITH_PREFIX.matcher(v);
        if (m.matches()) {
            String prefix = m.group(1).toUpperCase(Locale.ROOT);
            String digits = m.group(2);
            // Кириллические двойники: «СР» (эс-эр кириллицей) — это SR.
            if ("СР".equals(prefix)) {
                prefix = "SR";
            }
            if ("ЦР".equals(prefix) || "КР".equals(prefix)) {
                prefix = "CR";
            }
            return new String[]{prefix + digits, prefix, digits};
        }
        if (CODE_DIGITS.matcher(v).matches()) {
            return new String[]{v, "", v};
        }
        return null;
    }

    private void buildIndex() {
        for (Item item : items) {
            List<Item> byD = byDigits.get(item.digits);
            if (byD == null) {
                byD = new ArrayList<>();
                byDigits.put(item.digits, byD);
            }
            byD.add(item);

            List<Item> byC = byCode.get(item.code);
            if (byC == null) {
                byC = new ArrayList<>();
                byCode.put(item.code, byC);
            }
            byC.add(item);
        }
    }

    /**
     * Найти позицию по номеру. prefix может быть пустым («SR/CR неизвестен»),
     * тогда ищем по цифрам среди всех префиксов — это спасает, когда
     * распознавание не разобрало буквы.
     */
    public Hit find(String prefix, String digits) {
        List<String> notes = new ArrayList<>();
        if (digits == null || digits.isEmpty()) {
            return new Hit(new ArrayList<>(), 0, notes);
        }
        List<Item> pool = byDigits.get(digits);
        if (pool == null || pool.isEmpty()) {
            // Похожие номера: одна неверно услышанная цифра.
            pool = similar(digits);
            if (!pool.isEmpty()) {
                notes.add("точного совпадения нет, похоже: " + pool.get(0).code);
            } else {
                return new Hit(new ArrayList<>(), 0, notes);
            }
        }
        List<Item> matches = new ArrayList<>();
        if (prefix != null && !prefix.isEmpty()) {
            for (Item it : pool) {
                if (prefix.equals(it.prefix)) {
                    matches.add(it);
                }
            }
            if (matches.isEmpty()) {
                notes.add("номера " + prefix + digits + " нет, но есть "
                        + pool.get(0).code);
                matches.addAll(pool);
            }
        } else {
            matches.addAll(pool);
        }
        matches = merge(matches);
        double total = 0;
        for (Item it : matches) {
            total += it.qty;
        }
        return new Hit(matches, total, notes);
    }

    /** Тот же номер в нескольких строках/ящиках — складываем в одну строку на ящик. */
    private static List<Item> merge(List<Item> in) {
        Map<String, Item> byKey = new LinkedHashMap<>();
        for (Item it : in) {
            String key = it.code + "|" + it.bin + "|" + it.sheet;
            Item prev = byKey.get(key);
            if (prev == null) {
                byKey.put(key, it);
            } else {
                byKey.put(key, new Item(prev.code, prev.prefix, prev.digits,
                        prev.qty + it.qty, prev.sheet, prev.name, prev.bin,
                        Math.min(prev.row, it.row)));
            }
        }
        return new ArrayList<>(byKey.values());
    }

    /** Расстояние Левенштейна ≤ 1 по цифрам. */
    private List<Item> similar(String digits) {
        List<Item> best = new ArrayList<>();
        if (digits.length() < 4) {
            return best;
        }
        for (Map.Entry<String, List<Item>> e : byDigits.entrySet()) {
            String cand = e.getKey();
            if (Math.abs(cand.length() - digits.length()) > 1) {
                continue;
            }
            if (oneEdit(digits, cand)) {
                best.addAll(e.getValue());
                if (best.size() > 4) {
                    break;
                }
            }
        }
        return best;
    }

    private static boolean oneEdit(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        int la = a.length();
        int lb = b.length();
        if (Math.abs(la - lb) > 1) {
            return false;
        }
        int i = 0;
        int j = 0;
        int diff = 0;
        while (i < la && j < lb) {
            if (a.charAt(i) == b.charAt(j)) {
                i++;
                j++;
                continue;
            }
            if (++diff > 1) {
                return false;
            }
            if (la > lb) {
                i++;
            } else if (lb > la) {
                j++;
            } else {
                i++;
                j++;
            }
        }
        return diff + (la - i) + (lb - j) <= 1;
    }

    /**
     * «1B4» → «Стеллаж 1 · Полка B · Ящик 4».
     *
     * Последние два символа кода — полка и ящик, всё, что левее — стеллаж
     * (чтобы «01B4» читалось как стеллаж 01, а не 0).
     */
    public static String locationText(String code) {
        if (code == null || code.trim().isEmpty()) {
            return "место не указано";
        }
        String c = code.trim().toUpperCase(Locale.ROOT);
        if (c.length() < 2) {
            return "ящик " + c;
        }
        char shelf = c.charAt(c.length() - 1);
        char polka = c.charAt(c.length() - 2);
        String stelez = c.substring(0, c.length() - 2);
        StringBuilder sb = new StringBuilder();
        if (!stelez.isEmpty()) {
            sb.append("Стеллаж ").append(stelez).append("  ·  ");
        }
        sb.append("Полка ").append(polka).append("  ·  Ящик ").append(shelf);
        return sb.toString();
    }

    /** Стоп-слова, которые не помогают искать название. */
    private static final java.util.Set<String> STOP = new java.util.HashSet<>(java.util.Arrays.asList(
            "на", "и", "с", "для", "по", "в", "из", "от", "до", "шт", "штук", "штуки",
            "найди", "найти", "сколько", "пожалуйста", "это", "там", "тут", "вот"));

    /** Нормализованные слова запроса/названия: нижний регистр, ё→е, без пунктуации. */
    static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) {
            return out;
        }
        String t = s.toLowerCase(Locale.ROOT).replace('ё', 'е')
                .replaceAll("[^\\p{L}\\p{Nd}]+", " ");
        for (String w : t.split(" ")) {
            if (w.length() >= 2 && !STOP.contains(w) && !out.contains(w)) {
                out.add(w);
            }
        }
        return out;
    }

    /**
     * Поиск по названию материала: все слова запроса должны встретиться
     * в названии (подстрокой — так «6205» находится в «подшипник 6205 2RS»).
     */
    public List<Item> findByName(String query) {
        List<String> want = tokens(query);
        List<Item> found = new ArrayList<>();
        if (want.isEmpty()) {
            return found;
        }
        for (Item it : items) {
            String hay = (it.name + " " + it.code).toLowerCase(Locale.ROOT).replace('ё', 'е');
            boolean all = true;
            for (String w : want) {
                if (!hay.contains(w)) {
                    all = false;
                    break;
                }
            }
            if (all) {
                found.add(it);
            }
        }
        found = merge(found);
        // Короче название — точнее совпадение; при равенстве — по номеру.
        found.sort((a, b) -> {
            int byLen = Integer.compare(a.name.length(), b.name.length());
            if (byLen != 0) {
                return byLen;
            }
            return a.code.compareTo(b.code);
        });
        if (found.size() > 60) {
            found = new ArrayList<>(found.subList(0, 60));
        }
        return found;
    }

    /** Человеческое число: 96 → «96», 96.5 → «96,5». */
    public static String formatQty(double qty) {
        if (qty == Math.rint(qty)) {
            return String.format(Locale.US, "%.0f", qty);
        }
        return String.format(Locale.US, "%.2f", qty).replace('.', ',');
    }
}
