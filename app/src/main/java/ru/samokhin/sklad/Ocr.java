package ru.samokhin.sklad;

import android.content.Context;
import android.net.Uri;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.util.ArrayList;
import java.util.List;

/**
 * Распознавание текста с фото шильдика: ML Kit, офлайн, латинский алфавит.
 *
 * Кириллицу ML Kit не поддерживает — русские надписи распознаются мусором,
 * поэтому на экран отдаём только осмысленные строки (артикулы: буквы + цифры),
 * а остальное пользователь поправит руками или скажет голосом.
 */
public final class Ocr {

    public interface Callback {
        void onText(String text);

        void onError(String message);
    }

    private Ocr() {
    }

    public static void recognize(Context ctx, Uri uri, Callback callback) {
        TextRecognizer recognizer = null;
        try {
            InputImage image = InputImage.fromFilePath(ctx, uri);
            recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            final TextRecognizer toClose = recognizer;
            recognizer.process(image)
                    .addOnSuccessListener(result -> {
                        closeQuietly(toClose);
                        callback.onText(pick(result));
                    })
                    .addOnFailureListener(e -> {
                        closeQuietly(toClose);
                        callback.onError("не смог прочитать фото: " + e.getMessage());
                    });
        } catch (Exception e) {
            closeQuietly(recognizer);
            callback.onError("фото не открылось: " + e.getMessage());
        }
    }

    private static void closeQuietly(TextRecognizer r) {
        if (r != null) {
            try {
                r.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** Выбрать из распознанного самые полезные строки: сначала с цифрами и буквами. */
    static String pick(Text result) {
        List<String> codes = new ArrayList<>();
        List<String> other = new ArrayList<>();
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                String s = line.getText().trim();
                if (s.length() < 3) {
                    continue;
                }
                boolean hasDigit = s.matches(".*\\d.*");
                boolean hasLetter = s.matches(".*[A-Za-zА-Яа-я].*");
                if (hasDigit && hasLetter) {
                    if (!codes.contains(s)) {
                        codes.add(s);
                    }
                } else if (hasLetter && !other.contains(s) && other.size() < 2) {
                    other.add(s);
                }
            }
        }
        List<String> out = new ArrayList<>();
        for (String s : codes) {
            if (out.size() >= 3) {
                break;
            }
            out.add(s);
        }
        if (out.isEmpty()) {
            out.addAll(other);
        }
        return String.join(" ", out).trim();
    }
}
