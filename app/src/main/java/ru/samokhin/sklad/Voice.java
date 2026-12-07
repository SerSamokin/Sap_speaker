package ru.samokhin.sklad;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Непрерывное распознавание речи системным движком Google (ru-RU).
 *
 * Один цикл: слушаем → пауза → результат → сразу начинаем слушать снова,
 * чтобы не жать кнопку на каждую позицию. Ошибки «не расслышал» и таймаут
 * тишины перезапускают цикл молча; отсутствие сети показывается на экране.
 */
public final class Voice implements RecognitionListener {

    public interface Callback {
        void onPartial(String text);

        void onFinal(String text);

        /** Текст ошибки для экрана; пусто — слушаем нормально. */
        void onProblem(String text);

        void onListening(boolean listening);
    }

    private final Context context;
    private final Callback callback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private boolean wantListening;
    private boolean restarting;
    private long lastStart;
    private String lastError = "";
    private int consecutiveErrors;

    public Voice(Context context, Callback callback) {
        this.context = context.getApplicationContext();
        this.callback = callback;
    }

    public static boolean available(Context ctx) {
        try {
            return SpeechRecognizer.isRecognitionAvailable(ctx);
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isListening() {
        return wantListening;
    }

    public void start() {
        if (wantListening) {
            return;
        }
        wantListening = true;
        consecutiveErrors = 0;
        emitListening(true);
        main.post(this::createAndListen);
    }

    private void createAndListen() {
        if (!wantListening) {
            return;
        }
        if (recognizer == null) {
            try {
                recognizer = SpeechRecognizer.createSpeechRecognizer(context);
                recognizer.setRecognitionListener(this);
            } catch (Exception e) {
                fail("распознавание недоступно: " + e.getMessage());
                return;
            }
        }
        try {
            lastStart = System.currentTimeMillis();
            recognizer.startListening(intent());
        } catch (Exception e) {
            scheduleRestart(800);
        }
    }

    private Intent intent() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU");
        intent.putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        // По одной позиции за фразу: тишина ~1.2 с завершает распознавание.
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 800L);
        return intent;
    }

    public void stop() {
        wantListening = false;
        restarting = false;
        main.removeCallbacksAndMessages(null);
        emitListening(false);
        if (recognizer != null) {
            try {
                recognizer.cancel();
            } catch (Exception ignored) {
            }
        }
    }

    public void destroy() {
        stop();
        if (recognizer != null) {
            try {
                recognizer.destroy();
            } catch (Exception ignored) {
            }
            recognizer = null;
        }
    }

    private void scheduleRestart(long delay) {
        if (!wantListening || restarting) {
            return;
        }
        restarting = true;
        main.postDelayed(() -> {
            restarting = false;
            if (wantListening) {
                createAndListen();
            }
        }, delay);
    }

    private void emitListening(boolean on) {
        try {
            callback.onListening(on);
        } catch (Exception ignored) {
        }
    }

    private void fail(String message) {
        lastError = message == null ? "ошибка распознавания" : message;
        wantListening = false;
        emitListening(false);
        try {
            callback.onProblem(lastError);
        } catch (Exception ignored) {
        }
    }

    // --------------------------------------------------------- RecognitionListener

    @Override
    public void onReadyForSpeech(Bundle params) {
        lastError = "";
        consecutiveErrors = 0;
        try {
            callback.onProblem("");
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onBeginningOfSpeech() {
    }

    @Override
    public void onRmsChanged(float rmsdB) {
    }

    @Override
    public void onBufferReceived(byte[] buffer) {
    }

    @Override
    public void onEndOfSpeech() {
    }

    @Override
    public void onError(int error) {
        consecutiveErrors++;
        String text;
        switch (error) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                text = ""; // просто тишина — перезапускаемся без паники
                break;
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                text = "нет связи с распознаванием (нужен интернет)";
                break;
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                text = "";
                break;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                fail("нет разрешения на микрофон");
                return;
            case SpeechRecognizer.ERROR_SERVER:
                text = "сервер распознавания ответил ошибкой";
                break;
            case SpeechRecognizer.ERROR_CLIENT:
                text = "";
                break;
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED:
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE:
                fail("русский язык не поддерживается движком распознавания");
                return;
            default:
                text = "ошибка распознавания (" + error + ")";
                break;
        }
        if (!text.isEmpty()) {
            lastError = text;
            try {
                callback.onProblem(text);
            } catch (Exception ignored) {
            }
        }
        long elapsed = System.currentTimeMillis() - lastStart;
        long delay = 300;
        if (error == SpeechRecognizer.ERROR_NETWORK
                || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                || error == SpeechRecognizer.ERROR_SERVER) {
            delay = Math.min(4000, 800L * Math.max(1, consecutiveErrors));
        } else if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
            delay = 700;
        } else if (elapsed < 700) {
            delay = 500; // слишком быстрый цикл — не крутимся вхолостую
        }
        scheduleRestart(delay);
    }

    @Override
    public void onResults(Bundle results) {
        String text = best(results);
        lastError = "";
        if (!text.isEmpty()) {
            try {
                callback.onFinal(text);
            } catch (Exception ignored) {
            }
        }
        scheduleRestart(260);
    }

    @Override
    public void onPartialResults(Bundle partialResults) {
        String text = best(partialResults);
        if (!text.isEmpty()) {
            try {
                callback.onPartial(text);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onEvent(int eventType, Bundle params) {
    }

    private static String best(Bundle bundle) {
        if (bundle == null) {
            return "";
        }
        ArrayList<String> list = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (list == null || list.isEmpty()) {
            return "";
        }
        String first = list.get(0);
        return first == null ? "" : first.trim();
    }

    public static String describeLanguage() {
        return Locale.getDefault().getLanguage();
    }
}
