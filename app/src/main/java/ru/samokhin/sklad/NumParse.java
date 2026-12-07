package ru.samokhin.sklad;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Разбор продиктованного номера: «сэр один два три четыре пять»,
 * «SR 123456», «эс эр сто двадцать три тысячи четыреста пятьдесят шесть».
 *
 * Google-распознавание обычно отдаёт цифры цифрами, но при диктовке по одной
 * цифре — через пробел, а числительные иногда словами. Здесь всё приводится
 * к виду (префикс, цифры); кандидатов несколько, потому что окончательно
 * решает сверка с таблицей склада.
 */
public final class NumParse {

    public static final class Query {
        public String prefix = "";
        public final List<String> candidates = new ArrayList<>();
        public final List<String> notes = new ArrayList<>();

        public boolean isEmpty() {
            return candidates.isEmpty();
        }
    }

    private static final String[] ONES = {
            "ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь",
            "девять", "десять", "одиннадцать", "двенадцать", "тринадцать",
            "четырнадцать", "пятнадцать", "шестнадцать", "семнадцать", "восемнадцать",
            "девятнадцать"
    };
    private static final String[] TENS = {
            "", "", "двадцать", "тридцать", "сорок", "пятьдесят", "шестьдесят",
            "семьдесят", "восемьдесят", "девяносто"
    };
    private static final String[] HUNDREDS = {
            "", "сто", "двести", "триста", "четыреста", "пятьсот", "шестьсот",
            "семьсот", "восемьсот", "девятьсот"
    };

    private static final Pattern DIGIT_RUN = Pattern.compile("\\d{3,10}");
    private static final Pattern DIGIT_TOKEN = Pattern.compile("^\\d{1,2}$");

    private NumParse() {
    }

    public static Query parse(String raw) {
        Query q = new Query();
        if (raw == null || raw.trim().isEmpty()) {
            return q;
        }
        String text = normalize(raw);
        q.prefix = detectPrefix(text, q.notes);

        // 1. Цифры, которые распознавание уже вернуло цифрами.
        addDigitCandidates(text, q);

        // 2. Числительные словами.
        addWordCandidates(text, q);

        // Убираем короткие и дубли, длинные — первыми: они вероятнее.
        List<String> uniq = new ArrayList<>();
        for (String c : q.candidates) {
            if (c.length() >= 4 && c.length() <= 10 && !uniq.contains(c)) {
                uniq.add(c);
            }
        }
        uniq.sort((a, b) -> b.length() - a.length());
        q.candidates.clear();
        q.candidates.addAll(uniq);
        return q;
    }

    static String normalize(String raw) {
        String s = raw.toLowerCase(Locale.ROOT).replace('ё', 'е');
        s = s.replace('‑', '-').replace('–', '-').replace('—', '-');
        s = s.replaceAll("[^\\p{L}\\p{Nd}\\s\\-]", " ");
        s = s.replaceAll("\\s+", " ").trim();
        return s;
    }

    /** Префикс SR/CR: латиницей или кириллическим «сэр», «эс эр», «си эр». */
    static String detectPrefix(String text, List<String> notes) {
        String lat = text.replaceAll("[^a-z]", " ");
        if (Pattern.compile("\\bsr\\b").matcher(text).find()
                || Pattern.compile("\\bs\\s*r\\b").matcher(lat).find()) {
            return "SR";
        }
        if (Pattern.compile("\\bcr\\b").matcher(text).find()) {
            return "CR";
        }
        String t = " " + text + " ";
        if (t.contains(" эс эр ") || t.contains(" эсэр ") || t.contains(" эсар ")
                || t.contains(" эсер ") || t.contains(" сэр ") || t.contains(" ср ")
                || t.contains(" эр эс ")) {
            if (t.contains(" эр эс ") && !t.contains(" эс эр ")) {
                notes.add("услышано «эр эс» — принято SR");
            }
            return "SR";
        }
        if (t.contains(" цэ эр ") || t.contains(" цээр ") || t.contains(" си эр ")
                || t.contains(" сиэр ") || t.contains(" цр ") || t.contains(" кр ")) {
            return "CR";
        }
        return "";
    }

    private static void addDigitCandidates(String text, Query q) {
        // Склейка одиночных цифр: «1 2 3 4 5» → «12345».
        StringBuilder run = new StringBuilder();
        for (String token : text.split("\\s+")) {
            if (token.matches("\\d{1,2}")) {
                run.append(token);
                continue;
            }
            flushRun(run, q);
        }
        flushRun(run, q);

        Matcher m = DIGIT_RUN.matcher(text.replace(" ", ""));
        while (m.find()) {
            q.candidates.add(m.group());
        }
    }

    private static void flushRun(StringBuilder run, Query q) {
        if (run.length() >= 4) {
            q.candidates.add(run.toString());
        }
        run.setLength(0);
    }

    /** «сто двадцать три тысячи четыреста пятьдесят шесть» → 123456. */
    private static void addWordCandidates(String text, Query q) {
        String[] tokens = text.split("[\\s-]+");
        int i = 0;
        while (i < tokens.length) {
            int j = i;
            List<String> words = new ArrayList<>();
            while (j < tokens.length && (numberWord(tokens[j]) != null || isScale(tokens[j]))) {
                words.add(tokens[j]);
                j++;
            }
            if (words.size() >= 2) {
                long value = wordsValue(words);
                if (value > 0) {
                    q.candidates.add(Long.toString(value));
                }
            }
            i = j > i ? j : i + 1;
        }
    }

    private static boolean isScale(String w) {
        return w.startsWith("тысяч") || w.startsWith("миллион") || w.startsWith("милион");
    }

    /** Сумма с учётом тысяч: «двенадцать тысяч триста» = 12300. */
    private static long wordsValue(List<String> words) {
        long total = 0;
        long current = 0;
        for (String w : words) {
            if (w.startsWith("миллион") || w.startsWith("милион")) {
                total += Math.max(1, current) * 1_000_000L;
                current = 0;
                continue;
            }
            if (w.startsWith("тысяч")) {
                total += Math.max(1, current) * 1000L;
                current = 0;
                continue;
            }
            Integer v = numberWord(w);
            if (v != null) {
                current += v;
            }
        }
        return total + current;
    }

    private static Integer numberWord(String word) {
        for (int i = 0; i < ONES.length; i++) {
            if (ONES[i].equals(word)) {
                return i;
            }
        }
        // Падежи и слитные формы: «пятого», «двойка», «тройка».
        if (word.startsWith("двойк")) {
            return 2;
        }
        if (word.startsWith("тройк")) {
            return 3;
        }
        if (word.startsWith("четверк")) {
            return 4;
        }
        if (word.startsWith("пятерк")) {
            return 5;
        }
        if (word.startsWith("шестерк")) {
            return 6;
        }
        if (word.startsWith("семерк")) {
            return 7;
        }
        if (word.startsWith("восьмерк")) {
            return 8;
        }
        if (word.startsWith("девятк")) {
            return 9;
        }
        for (int i = 2; i < TENS.length; i++) {
            if (word.startsWith(TENS[i])) {
                return i * 10;
            }
        }
        for (int i = 1; i < HUNDREDS.length; i++) {
            if (word.startsWith(HUNDREDS[i])) {
                return i * 100;
            }
        }
        return null;
    }

    /** Одиночные цифры-токены без префикса — для ручного ввода и подсказок. */
    public static boolean looksLikeCode(String text) {
        String t = normalize(text).replace(" ", "");
        return Pattern.compile("^(sr|cr)?\\d{3,10}$").matcher(t).find();
    }

    static boolean isDigitToken(String token) {
        return DIGIT_TOKEN.matcher(token).matches();
    }
}
