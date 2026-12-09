package com.fyt.carlauncher;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * Garde la trace du dernier plantage de l'app pour l'envoyer au démarrage suivant.
 *
 * Seuls le type d'erreur et les lignes de code sont gardés : le message d'une erreur peut contenir une donnée
 * personnelle (adresse, nom, numéro) et le rapport est public.
 */
final class CrashLog {

    private static final int MAX_FRAMES = 40;
    private static boolean installed;

    private CrashLog() {}

    static void install(Context context) {
        if (installed) return;
        installed = true;
        final Context app = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try (FileOutputStream out = new FileOutputStream(file(app))) {
                out.write(describe(thread, error).getBytes("UTF-8"));
            } catch (Throwable ignored) {
            }
            if (previous != null) previous.uncaughtException(thread, error);   // comportement normal d'Android
        });
    }

    private static File file(Context app) {
        return new File(app.getFilesDir(), "last_crash.txt");
    }

    private static String describe(Thread thread, Throwable error) {
        StringBuilder sb = new StringBuilder();
        sb.append("Version ").append(BuildConfig.VERSION_NAME).append(", fil ").append(thread.getName()).append('\n');
        int depth = 0;
        for (Throwable t = error; t != null && depth < 5; t = t.getCause(), depth++) {
            sb.append(depth == 0 ? "" : "causé par ").append(t.getClass().getName()).append('\n');
            StackTraceElement[] frames = t.getStackTrace();
            for (int i = 0; i < frames.length && i < MAX_FRAMES; i++) sb.append("  ").append(frames[i]).append('\n');
        }
        return sb.toString();
    }

    /** Dernier plantage pas encore envoyé, ou null. */
    static String read(Context context) {
        File f = file(context);
        if (!f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            return buf.size() > 0 ? buf.toString("UTF-8") : null;
        } catch (Exception e) {
            return null;
        }
    }

    static void clear(Context context) {
        file(context).delete();
    }
}
