package com.dantedml.grabadora;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

/** Usa el micrófono de unos audífonos Bluetooth (Android 12 o más). */
class Bluetooth {
    static boolean headset(AudioDeviceInfo d) {
        int t = d.getType();
        return t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                || Build.VERSION.SDK_INT >= 31 && t == AudioDeviceInfo.TYPE_BLE_HEADSET;
    }

    /** Los audífonos con micrófono disponibles, o null. */
    static AudioDeviceInfo device(Context c) {
        if (Build.VERSION.SDK_INT < 31) return null;
        for (AudioDeviceInfo d : c.getSystemService(AudioManager.class).getAvailableCommunicationDevices()) {
            if (headset(d)) return d;
        }
        return null;
    }

    /** Conecta el canal de llamada, que es el único por el que llega su micrófono. */
    static boolean start(Context c) {
        AudioDeviceInfo d = device(c);
        if (d == null || Build.VERSION.SDK_INT < 31) return false;
        AudioManager audio = c.getSystemService(AudioManager.class);
        audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
        if (audio.setCommunicationDevice(d)) return true;
        audio.setMode(AudioManager.MODE_NORMAL);
        return false;
    }

    /** Si hay algún audífono Bluetooth conectado, con o sin micrófono. */
    static boolean connected(Context c) {
        for (AudioDeviceInfo d : c.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_ALL)) {
            if (headset(d) || d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true;
        }
        return false;
    }

    static void warn(Context c, String message) {
        android.widget.Toast.makeText(c, "🎧 " + message, android.widget.Toast.LENGTH_LONG).show();
        android.os.Vibrator v = c.getSystemService(android.os.Vibrator.class);
        if (v != null) v.vibrate(android.os.VibrationEffect.createOneShot(250, 160));
    }

    static AudioDeviceInfo input(Context c) {
        for (AudioDeviceInfo d : c.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            if (headset(d)) return d;
        }
        return null;
    }

    static void stop(Context c) {
        if (Build.VERSION.SDK_INT < 31) return;
        AudioManager audio = c.getSystemService(AudioManager.class);
        audio.clearCommunicationDevice();
        audio.setMode(AudioManager.MODE_NORMAL);
    }
}
