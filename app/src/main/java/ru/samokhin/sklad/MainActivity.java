package ru.samokhin.sklad;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Один экран: слушаем номер → показываем количество.
 *
 * Автопрослушивание включается сразу после выдачи разрешения на микрофон:
 * на складе руки заняты, нажимать кнопку на каждую позицию не нужно.
 */
public class MainActivity extends Activity implements Voice.Callback {

    private static final int REQ_MIC = 10;
    private static final int REQ_TREE = 11;
    private static final int REQ_PHOTO = 12;
    private static final String KEY_PHOTO_URI = "photo_uri";

    private static final int BG = 0xFF101418;
    private static final int CARD = 0xFF1B2127;
    private static final int TEXT = 0xFFF2F5F7;
    private static final int MUTED = 0xFF8B98A5;
    private static final int ACCENT = 0xFF3DDC84;
    private static final int WARN = 0xFFFFB020;
    private static final int BAD = 0xFFFF5A5F;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextView heard;
    private TextView code;
    private TextView qty;
    private TextView unit;
    private TextView place;
    private TextView breakdown;
    private TextView dataLine;
    private TextView hint;
    private LinearLayout mode1;
    private LinearLayout resultsList;
    private Button modeNumber;
    private Button modeName;
    private int mode;
    private Button listenButton;
    private ProgressBar progress;
    private EditText manual;

    private Voice voice;
    private Inventory inventory;
    private boolean loading;
    private String lastShownCode = "";
    private long lastShowAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildUi());

        voice = new Voice(this, this);
        setMode(0);

        if (!Voice.available(this)) {
            hint.setText("На телефоне нет системного распознавания речи (Google). "
                    + "Установи/включи «Google» и русский язык офлайн-распознавания.");
            listenButton.setEnabled(false);
        } else {
            askMic();
        }

        loadInventory(false);
    }

    // ---------------------------------------------------------------- интерфейс

    private View buildUi() {
        int pad = dp(16);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(pad, pad, pad, pad);

        // Верх прокручивается, а «Слушать» и поле ввода закреплены внизу:
        // при крупном системном шрифте иначе низ уезжает за экран.
        ScrollView contentScroll = new ScrollView(this);
        contentScroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Склад", 22, TEXT, true);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(32), 1f));
        Button folder = smallButton("Папка");
        folder.setOnClickListener(v -> pickFolder());
        top.addView(folder);
        content.addView(top);

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setPadding(0, dp(10), 0, 0);
        modeNumber = new Button(this);
        modeNumber.setText("По номеру");
        modeNumber.setAllCaps(false);
        modeNumber.setTextSize(15);
        modeNumber.setOnClickListener(v -> setMode(0));
        modeRow.addView(modeNumber, new LinearLayout.LayoutParams(0, dp(44), 1f));

        modeName = new Button(this);
        modeName.setText("По названию");
        modeName.setAllCaps(false);
        modeName.setTextSize(15);
        modeName.setOnClickListener(v -> setMode(1));
        modeRow.addView(modeName, new LinearLayout.LayoutParams(0, dp(44), 1f));
        content.addView(modeRow);

        dataLine = text("", 12, MUTED, false);
        dataLine.setPadding(0, dp(2), 0, dp(10));
        dataLine.setOnClickListener(v -> loadInventory(true));
        content.addView(dataLine);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(CARD);
        int cp = dp(14);
        card.setPadding(cp, cp, cp, cp);

        heard = text("", 15, MUTED, false);
        heard.setMinHeight(dp(22));
        card.addView(heard);

        mode1 = new LinearLayout(this);
        mode1.setOrientation(LinearLayout.VERTICAL);
        card.addView(mode1);

        code = text("—", 26, TEXT, true);
        code.setPadding(0, dp(6), 0, 0);
        mode1.addView(code);

        LinearLayout qtyRow = new LinearLayout(this);
        qtyRow.setOrientation(LinearLayout.HORIZONTAL);
        qtyRow.setGravity(Gravity.BOTTOM);
        qty = text("", 92, TEXT, true);
        qty.setIncludeFontPadding(false);
        qty.setSingleLine(true);
        qty.setAutoSizeTextTypeUniformWithConfiguration(40, 92, 1,
                TypedValue.COMPLEX_UNIT_SP);
        qtyRow.addView(qty, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        unit = text("", 26, MUTED, true);
        unit.setPadding(dp(10), 0, 0, dp(14));
        qtyRow.addView(unit);
        mode1.addView(qtyRow);

        place = text("", 24, TEXT, true);
        place.setPadding(0, dp(2), 0, dp(8));
        mode1.addView(place);

        breakdown = text("", 14, MUTED, false);
        mode1.addView(breakdown);

        resultsList = new LinearLayout(this);
        resultsList.setOrientation(LinearLayout.VERTICAL);
        resultsList.setVisibility(View.GONE);
        card.addView(resultsList);

        hint = text("", 13, WARN, false);
        hint.setPadding(0, dp(6), 0, 0);
        card.addView(hint);

        content.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        contentScroll.addView(content);
        root.addView(contentScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        progress = new ProgressBar(this);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        prLp.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(progress, prLp);

        listenButton = new Button(this);
        listenButton.setText("СЛУШАЮ");
        listenButton.setTextSize(20);
        listenButton.setAllCaps(false);
        listenButton.setTypeface(null, Typeface.BOLD);
        listenButton.setTextColor(0xFF06210F);
        listenButton.setOnClickListener(v -> toggleListening());
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(64));
        lbLp.topMargin = dp(10);
        root.addView(listenButton, lbLp);

        LinearLayout manualRow = new LinearLayout(this);
        manualRow.setOrientation(LinearLayout.HORIZONTAL);
        manualRow.setPadding(0, dp(10), 0, 0);

        manual = new EditText(this);
        manual.setHint("или ввести вручную: SR12345");
        manual.setTextSize(16);
        manual.setTextColor(TEXT);
        manual.setHintTextColor(MUTED);
        manual.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        manual.setSingleLine(true);
        manualRow.addView(manual, new LinearLayout.LayoutParams(0, dp(48), 1f));

        Button photo = smallButton("Фото");
        photo.setOnClickListener(v -> takePhoto());
        manualRow.addView(photo);

        Button find = smallButton("Найти");
        find.setOnClickListener(v -> searchManual());
        manualRow.addView(find);
        root.addView(manualRow);

        styleListen(false);
        return root;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        return t;
    }

    private Button smallButton(String caption) {
        Button b = new Button(this);
        b.setText(caption);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(TEXT);
        b.setOnClickListener(null);
        return b;
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void styleListen(boolean listening) {
        listenButton.setText(listening ? "СЛУШАЮ · стоп" : "СЛУШАТЬ");
        listenButton.setTextSize(listening ? 18 : 20);
        listenButton.setBackgroundColor(listening ? ACCENT : 0xFF2A333C);
        listenButton.setTextColor(listening ? 0xFF06210F : TEXT);
    }

    // ------------------------------------------------------------------ данные

    /** Загрузить выгрузку: свежий файл из папки или уже скопированный. */
    private void loadInventory(boolean force) {
        if (loading) {
            return;
        }
        loading = true;
        progress.setVisibility(View.VISIBLE);
        dataLine.setText("Читаю таблицу…");
        new Thread(() -> {
            String error = null;
            Inventory loaded = null;
            try {
                Storage.Found found = Storage.latest(MainActivity.this);
                File copy = new File(getFilesDir(), Storage.COPY_NAME);
                boolean needCopy = found != null && (force || !copy.exists()
                        || copy.length() != found.size
                        || prefsMtime() != found.modified);
                if (found != null && needCopy) {
                    copy = Storage.copy(MainActivity.this, found);
                    Storage.prefs(MainActivity.this).edit()
                            .putString(Storage.KEY_NAME, found.name)
                            .putLong(Storage.KEY_SIZE, found.size)
                            .putLong(Storage.KEY_MTIME, found.modified)
                            .commit();
                }
                if (!copy.exists()) {
                    error = "Нет файла выгрузки. Нажми «Папка» и выбери «Загрузки» — "
                            + "приложение само возьмёт самый свежий .xlsx.";
                } else {
                    loaded = Inventory.load(copy, Storage.prefs(MainActivity.this)
                            .getString(Storage.KEY_NAME, "sap.xlsx"));
                    Storage.prefs(MainActivity.this).edit()
                            .putLong(Storage.KEY_LOADED, loaded.loadedAt)
                            .putInt(Storage.KEY_SHEETS, loaded.sheets)
                            .putInt(Storage.KEY_ITEMS, loaded.itemCount())
                            .putInt(Storage.KEY_SKIPPED, loaded.skippedSheets)
                            .putString(Storage.KEY_ERROR, "")
                            .commit();
                    if (loaded.itemCount() == 0) {
                        error = "В файле не нашёл колонки «номер | количество».";
                    }
                }
            } catch (Exception e) {
                error = "Не смог прочитать файл: " + e.getClass().getSimpleName()
                        + " " + e.getMessage();
                Storage.prefs(MainActivity.this).edit()
                        .putString(Storage.KEY_ERROR, error).commit();
            }
            final String err = error;
            final Inventory inv = loaded;
            ui.post(() -> {
                loading = false;
                progress.setVisibility(View.GONE);
                inventory = inv;
                renderDataLine();
                if (err != null) {
                    hint.setText(err);
                }
            });
        }).start();
    }

    private long prefsMtime() {
        return Storage.prefs(this).getLong(Storage.KEY_MTIME, -1);
    }

    private void renderDataLine() {
        if (inventory == null) {
            dataLine.setText("Таблица не загружена — нажми, чтобы обновить");
            return;
        }
        String when = new SimpleDateFormat("dd.MM HH:mm", Locale.US)
                .format(new Date(inventory.loadedAt));
        String name = inventory.fileName;
        if (name.length() > 34) {
            name = name.substring(0, 31) + "…";
        }
        dataLine.setText(name + " · " + inventory.sheets + " вкладок · "
                + inventory.itemCount() + " позиций · " + when);
    }

    // ------------------------------------------------------------------- голос

    private void askMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            startVoice();
        } else {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startVoice();
            } else {
                hint.setText("Без микрофона голосом не получится. Разрешение можно выдать "
                        + "в настройках приложения.");
            }
        }
    }

    private void startVoice() {
        if (!Voice.available(this)) {
            return;
        }
        voice.start();
    }

    private void toggleListening() {
        if (voice.isListening()) {
            voice.stop();
            styleListen(false);
        } else {
            hint.setText("");
            voice.start();
        }
    }

    @Override
    public void onPartial(String text) {
        heard.setText("слышу: " + text);
        heard.setTextColor(MUTED);
        if (mode == 0) {
            resolve(text, true);
        }
    }

    @Override
    public void onFinal(String text) {
        heard.setText("слышу: " + text);
        heard.setTextColor(TEXT);
        if (mode == 0) {
            resolve(text, false);
        } else {
            resolveByName(text);
        }
    }

    @Override
    public void onProblem(String text) {
        hint.setText(text);
    }

    @Override
    public void onListening(boolean listening) {
        styleListen(listening);
    }

    // ------------------------------------------------------------------- поиск

    private void searchManual() {
        String text = manual.getText().toString().trim();
        if (text.isEmpty()) {
            hint.setText("Введи номер, например SR12345");
            return;
        }
        hint.setText("");
        if (mode == 0) {
            resolve(text, false);
        } else {
            resolveByName(text);
        }
    }

    // ------------------------------------------------------- режим «по названию»

    /** Переключение режима: по номеру / по названию материала. */
    private void setMode(int m) {
        mode = m;
        boolean byNumber = m == 0;
        if (mode1 != null) {
            mode1.setVisibility(byNumber ? View.VISIBLE : View.GONE);
        }
        if (resultsList != null) {
            resultsList.setVisibility(byNumber ? View.GONE : View.VISIBLE);
        }
        if (modeNumber != null && modeName != null) {
            modeNumber.setBackgroundColor(byNumber ? ACCENT : 0xFF2A333C);
            modeNumber.setTextColor(byNumber ? 0xFF06210F : TEXT);
            modeName.setBackgroundColor(byNumber ? 0xFF2A333C : ACCENT);
            modeName.setTextColor(byNumber ? TEXT : 0xFF06210F);
        }
        if (heard != null) {
            heard.setText(byNumber ? "" : "назови или впиши название с шильдика");
        }
        if (hint != null) {
            hint.setText("");
        }
        if (manual != null) {
            manual.setHint(byNumber ? "или ввести вручную: SR12345"
                    : "или ввести: подшипник 6205");
        }
        if (resultsList != null) {
            resultsList.removeAllViews();
        }
    }

    /** Поиск по названию материала: все слова запроса должны встретиться. */
    private void resolveByName(String text) {
        if (inventory == null) {
            hint.setText("Таблица ещё не загружена");
            return;
        }
        List<Inventory.Item> found = inventory.findByName(text);
        resultsList.removeAllViews();
        if (found.isEmpty()) {
            resultsList.addView(rowText("Ничего не нашлось по: «" + text.trim() + "»",
                    16, BAD, true));
            resultsList.addView(rowText("Попробуй меньше слов или другое написание "
                    + "(например, только артикул).", 13, MUTED, false));
            return;
        }
        resultsList.addView(rowText("Найдено: " + found.size(), 14, MUTED, false));
        for (Inventory.Item it : found) {
            resultsList.addView(resultRow(it));
        }
    }

    private TextView rowText(String s, int sp, int color, boolean bold) {
        TextView t = text(s, sp, color, bold);
        t.setPadding(0, dp(8), 0, dp(4));
        return t;
    }

    /**
     * Строка результата: название, количество, место — в столбик.
     * Горизонтальная пара «имя + число» с weight ломает измерение высоты,
     * когда имя переносится на вторую строку: текст наезжает на строку места.
     */
    private View resultRow(Inventory.Item it) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF222A31);
        int p = dp(10);
        box.setPadding(p, dp(8), p, dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        box.setLayoutParams(lp);

        String name = it.name == null || it.name.isEmpty() ? it.code : it.name;
        TextView nameView = text(name, 16, TEXT, false);
        nameView.setMaxLines(3);
        nameView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(nameView);

        LinearLayout qtyRow = new LinearLayout(this);
        qtyRow.setOrientation(LinearLayout.HORIZONTAL);
        qtyRow.setGravity(Gravity.BOTTOM);
        qtyRow.setPadding(0, dp(4), 0, 0);
        TextView qtyView = text(Inventory.formatQty(it.qty), 28, ACCENT, true);
        qtyView.setIncludeFontPadding(false);
        qtyRow.addView(qtyView);
        TextView unitView = text(" шт", 14, MUTED, true);
        qtyRow.addView(unitView);
        box.addView(qtyRow);

        TextView where = text(Inventory.locationText(it.bin) + "  ·  " + it.code,
                13, MUTED, false);
        where.setPadding(0, dp(2), 0, 0);
        box.addView(where);
        return box;
    }

    /** Найти номер в таблице и показать результат. */
    private void resolve(String text, boolean partial) {
        if (inventory == null) {
            hint.setText("Таблица ещё не загружена");
            return;
        }
        NumParse.Query q = NumParse.parse(text);
        if (q.isEmpty()) {
            if (!partial) {
                showNotFound("Не расслышал номер", text, "");
            }
            return;
        }
        Inventory.Hit hit = null;
        String usedDigits = "";
        for (String digits : q.candidates) {
            Inventory.Hit h = inventory.find(q.prefix, digits);
            if (!h.items.isEmpty()) {
                hit = h;
                usedDigits = digits;
                break;
            }
        }
        if (hit == null || hit.items.isEmpty()) {
            if (!partial) {
                showNotFound(usedDigits.isEmpty() ? "Нет в таблице" : "Нет в таблице: "
                        + (q.prefix.isEmpty() ? "" : q.prefix) + usedDigits, text, q.prefix);
            }
            return;
        }
        showHit(hit, q, text, partial);
    }

    private void showHit(Inventory.Hit hit, NumParse.Query q, String spoken, boolean partial) {
        String firstCode = hit.items.get(0).code;
        // Один и тот же номер: не дёргаем экран на каждом частичном результате.
        long now = System.currentTimeMillis();
        if (partial && firstCode.equals(lastShownCode) && now - lastShowAt < 1500) {
            return;
        }
        lastShownCode = firstCode;
        lastShowAt = now;

        code.setText(firstCode);
        code.setTextColor(TEXT);
        qty.setText(Inventory.formatQty(hit.total));
        qty.setTextColor(partial ? 0xFFB8C4CF : ACCENT);
        unit.setText("шт");

        java.util.Set<String> bins = new java.util.LinkedHashSet<>();
        for (Inventory.Item it : hit.items) {
            bins.add(it.bin == null ? "" : it.bin);
        }
        StringBuilder sb = new StringBuilder();
        if (bins.size() == 1) {
            place.setText(Inventory.locationText(bins.iterator().next()));
            place.setTextColor(ACCENT);
            if (hit.items.size() > 1) {
                // Одна позиция в нескольких строках одной вкладки — просто сумма.
                sb.append("строк: ").append(hit.items.size());
            }
        } else {
            place.setText("Разные места хранения");
            place.setTextColor(WARN);
            for (Inventory.Item it : hit.items) {
                if (sb.length() > 0) {
                    sb.append("\n");
                }
                sb.append(Inventory.locationText(it.bin)).append(": ")
                        .append(Inventory.formatQty(it.qty));
            }
        }
        for (String note : hit.notes) {
            if (sb.length() > 0) {
                sb.append("\n");
            }
            sb.append(note);
        }
        if (!q.notes.isEmpty()) {
            if (sb.length() > 0) {
                sb.append("\n");
            }
            sb.append(String.join("; ", q.notes));
        }
        breakdown.setText(sb.toString());
    }

    private void showNotFound(String headline, String spoken, String prefix) {
        code.setText(headline);
        code.setTextColor(BAD);
        qty.setText("");
        unit.setText("");
        place.setText("");
        breakdown.setText(prefix.isEmpty() ? "" : "префикс: " + prefix);
        lastShownCode = "";
    }

    // --------------------------------------------------------------------- фото

    /** Снять шильдик камерой и распознать текст. */
    private void takePhoto() {
        try {
            File dir = new File(getCacheDir(), "photo");
            if (!dir.exists() && !dir.mkdirs()) {
                hint.setText("не смог создать папку для фото");
                return;
            }
            File file = new File(dir, "shildik.jpg");
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", file);
            Storage.prefs(this).edit().putString(KEY_PHOTO_URI, uri.toString()).commit();
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (intent.resolveActivity(getPackageManager()) == null) {
                hint.setText("Камера не найдена на телефоне");
                return;
            }
            startActivityForResult(intent, REQ_PHOTO);
        } catch (Exception e) {
            hint.setText("Камера не открылась: " + e.getMessage());
        }
    }

    private void runOcr(Uri uri) {
        hint.setText("Читаю шильдик…");
        progress.setVisibility(View.VISIBLE);
        Ocr.recognize(this, uri, new Ocr.Callback() {
            @Override
            public void onText(String text) {
                progress.setVisibility(View.GONE);
                if (text == null || text.isEmpty()) {
                    hint.setText("На фото не нашёл текст. Сфотографируй ближе, ровнее "
                            + "и без бликов.");
                    return;
                }
                hint.setText("Проверь распознанное и поправь, если нужно:");
                manual.setText(text);
                manual.setSelection(manual.getText().length());
                if (mode == 1) {
                    resolveByName(text);
                } else {
                    resolve(text, false);
                }
            }

            @Override
            public void onError(String message) {
                progress.setVisibility(View.GONE);
                hint.setText(message);
            }
        });
    }

    // -------------------------------------------------------------------- папка

    private void pickFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_TREE);
        } catch (Exception e) {
            hint.setText("Файловый менеджер не открылся: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PHOTO) {
            if (resultCode == RESULT_OK) {
                String saved = Storage.prefs(this).getString(KEY_PHOTO_URI, "");
                if (!saved.isEmpty()) {
                    runOcr(Uri.parse(saved));
                }
            }
            return;
        }
        if (requestCode == REQ_TREE && resultCode == RESULT_OK && data != null) {
            Storage.saveTree(this, data);
            hint.setText("");
            inventory = null;
            loadInventory(true);
        }
    }

    @Override
    protected void onDestroy() {
        if (voice != null) {
            voice.destroy();
        }
        super.onDestroy();
    }
}
