package com.fyt.carlauncher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Clavier de l'app, à la place du clavier blanc d'Android qui cachait la moitié de l'écran.
 * Il reste dans son panneau : la musique et la vitesse restent visibles.
 * Appui long sur A, C, E, I, O ou U : lettre accentuée.
 */
final class Keyboard {

    private static final String DIGITS = "1234567890";
    private static final String[] LETTERS = {"QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM’"};
    private static final String PLAIN = "ACEIOU", ACCENTED = "ÀÇÉÎÔÙ";
    private static final long REPEAT_DELAY_MS = 400, REPEAT_MS = 70;

    private final Context ctx;
    private final LinearLayout box;
    private final EditText input;
    private final ClickSound sound;
    private final int rowHeight;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable repeatDelete = new Runnable() {
        @Override
        public void run() {
            delete();
            handler.postDelayed(this, REPEAT_MS);
        }
    };

    /** Remplit {@code box} (LinearLayout vertical) et remplace le clavier d'Android pour {@code input}. */
    Keyboard(Context ctx, LinearLayout box, EditText input, boolean digits, ClickSound sound, Runnable onSearch) {
        this.ctx = ctx;
        this.box = box;
        this.input = input;
        this.sound = sound;
        rowHeight = Keypad.dp(ctx, 50);

        if (digits) addChars(row(), DIGITS);
        addChars(row(), LETTERS[0]);
        LinearLayout middle = row();
        space(middle);
        addChars(middle, LETTERS[1]);
        space(middle);
        LinearLayout last = row();
        addChars(last, LETTERS[2]);
        addDelete(last);

        LinearLayout bottom = row();
        icon(bottom, R.drawable.ic_keyboard_hide, "Cacher le clavier", 1.5f).setOnClickListener(v -> {
            sound.play();
            hide();
        });
        addChars(bottom, "É-");
        label(bottom, "espace", 4f, R.drawable.bg_key).setOnClickListener(v -> press(' '));
        label(bottom, "Rechercher", 2.5f, R.drawable.bg_key_blue).setOnClickListener(v -> {
            sound.play();
            onSearch.run();
            hide();
        });

        input.setShowSoftInputOnFocus(false);
        input.setOnClickListener(v -> show());
        input.setOnFocusChangeListener((v, focused) -> { if (focused) show(); });
    }

    boolean isShown() {
        return box.getVisibility() == View.VISIBLE;
    }

    void show() {
        box.setVisibility(View.VISIBLE);
    }

    void hide() {
        handler.removeCallbacks(repeatDelete);
        box.setVisibility(View.GONE);
    }

    // ---------------------------------------------------------------- saisie

    private void press(char c) {
        sound.play();
        Editable text = input.getText();
        int start = Math.max(0, Math.min(input.getSelectionStart(), input.getSelectionEnd()));
        int end = Math.max(start, Math.max(input.getSelectionStart(), input.getSelectionEnd()));
        // Majuscule au début de chaque mot : noms de rues et de personnes.
        boolean wordStart = start == 0 || " -’".indexOf(text.charAt(start - 1)) >= 0;
        text.replace(start, end, String.valueOf(wordStart ? c : Character.toLowerCase(c)));
    }

    private void delete() {
        Editable text = input.getText();
        int start = Math.min(input.getSelectionStart(), input.getSelectionEnd());
        int end = Math.max(input.getSelectionStart(), input.getSelectionEnd());
        if (start < 0) return;
        if (start == end) start = Math.max(0, start - 1);
        if (start < end) text.delete(start, end);
    }

    // ---------------------------------------------------------------- touches

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(ctx);
        r.setWeightSum(10f);
        box.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight));
        return r;
    }

    private void space(LinearLayout row) {
        row.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 0.5f));
    }

    private void addChars(LinearLayout row, String chars) {
        for (int i = 0; i < chars.length(); i++) {
            final char c = chars.charAt(i);
            TextView key = label(row, String.valueOf(c), 1f, R.drawable.bg_key);
            key.setOnClickListener(v -> press(c));
            final int accent = PLAIN.indexOf(c);
            if (accent >= 0) {
                key.setOnLongClickListener(v -> {
                    press(ACCENTED.charAt(accent));
                    return true;
                });
            }
        }
    }

    private void addDelete(LinearLayout row) {
        View key = icon(row, R.drawable.ic_backspace, "Effacer", 2f);
        key.setClickable(true);
        key.setOnTouchListener((v, e) -> {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                sound.play();
                delete();
                handler.postDelayed(repeatDelete, REPEAT_DELAY_MS);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(repeatDelete);
            }
            return false;
        });
    }

    private TextView label(LinearLayout row, String text, float weight, int background) {
        TextView key = new TextView(ctx);
        key.setText(text);
        key.setGravity(Gravity.CENTER);
        key.setTextColor(0xFFFFFFFF);
        // En dp : la taille du texte d'Android (125 % sur cette radio) ferait déborder les touches.
        key.setTextSize(TypedValue.COMPLEX_UNIT_DIP, text.length() == 1 ? 23 : 18);
        add(row, key, weight, background);
        return key;
    }

    private View icon(LinearLayout row, int image, String description, float weight) {
        ImageView key = new ImageView(ctx);
        key.setImageResource(image);
        key.setColorFilter(0xFFFFFFFF);
        key.setScaleType(ImageView.ScaleType.CENTER);
        key.setContentDescription(description);
        add(row, key, weight, R.drawable.bg_key_dark);
        return key;
    }

    private void add(LinearLayout row, View key, float weight, int background) {
        key.setBackgroundResource(background);
        key.setSoundEffectsEnabled(false);
        // Prendre le focus ferait perdre le curseur du champ.
        key.setFocusable(false);
        row.addView(key, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight));
    }
}
