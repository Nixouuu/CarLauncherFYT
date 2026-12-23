package com.fyt.carlauncher;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

import java.util.List;

/**
 * Son des appels vu par Android (profil « HFP client », le côté voiture du mains libres).
 *
 * U_HFP du service FYT repasse souvent à 0 moins d'une seconde après être passé à 1, et sa commande C_HFP
 * est une bascule. Android 8.1 donne l'état réel et deux commandes séparées (connecter / couper le son).
 * L'API est cachée mais accessible par réflexion jusqu'à Android 8.1 ; il ne faut que BLUETOOTH et
 * BLUETOOTH_ADMIN (permissions normales). Absente ou refusée : {@link #state()} répond {@link #UNKNOWN}
 * et FytBt garde les commandes FYT.
 */
final class HfpAudio {

    static final int UNKNOWN = -1, ON_PHONE = 0, CONNECTING = 1, ON_CAR = 2;

    private static final int PROFILE_HEADSET_CLIENT = 16;
    private static final String ACTION_AUDIO_STATE =
            "android.bluetooth.headsetclient.profile.action.AUDIO_STATE_CHANGED";

    interface Listener {
        void onAudioState(int state);
    }

    private final Listener listener;
    private BluetoothProfile proxy;
    private boolean opened;
    private String error;

    HfpAudio(Listener listener) {
        this.listener = listener;
    }

    void open(Context app) {
        if (opened) return;
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) return;
            opened = adapter.getProfileProxy(app, new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile p) {
                    proxy = p;
                }

                @Override
                public void onServiceDisconnected(int profile) {
                    proxy = null;
                }
            }, PROFILE_HEADSET_CLIENT);
            if (!opened) return;
            app.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    listener.onAudioState(intent.getIntExtra(BluetoothProfile.EXTRA_STATE, UNKNOWN));
                }
            }, new IntentFilter(ACTION_AUDIO_STATE));
        } catch (Exception e) {
            error = e.getClass().getSimpleName();
        }
    }

    int state() {
        Object r = call("getAudioState");
        return r instanceof Integer ? (Integer) r : UNKNOWN;
    }

    /** Envoie le son sur le téléphone (true) ou dans l'auto (false). @return vrai si Android a accepté. */
    boolean route(boolean toPhone) {
        return Boolean.TRUE.equals(call(toPhone ? "disconnectAudio" : "connectAudio"));
    }

    private Object call(String method) {
        BluetoothProfile p = proxy;
        if (p == null) return null;
        try {
            List<BluetoothDevice> devices = p.getConnectedDevices();
            if (devices == null || devices.isEmpty()) return null;
            return p.getClass().getMethod(method, BluetoothDevice.class).invoke(p, devices.get(0));
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            error = method + " : " + cause.getClass().getSimpleName();
            return null;
        }
    }

    /** Pour le diagnostic : aucune adresse ni nom d'appareil. */
    String status() {
        return (proxy != null ? "accessible" : "non accessible") + " état=" + state()
                + (error != null ? " erreur=" + error : "");
    }
}
