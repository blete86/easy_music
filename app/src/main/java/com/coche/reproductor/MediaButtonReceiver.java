package com.coche.reproductor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.view.KeyEvent;

public class MediaButtonReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();

        // Pausa automatica si se apaga el coche o se desconecta el Bluetooth A2DP
        if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(action)) {
            MainActivity.dispatchExternalCommand("PAUSE");
            return;
        }

        if (Intent.ACTION_MEDIA_BUTTON.equals(action)) {
            KeyEvent event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
            if (event != null && event.getAction() == KeyEvent.ACTION_DOWN) {
                switch (event.getKeyCode()) {
                    case KeyEvent.KEYCODE_MEDIA_PLAY:
                        MainActivity.dispatchExternalCommand("PLAY");
                        break;
                    case KeyEvent.KEYCODE_MEDIA_PAUSE:
                        MainActivity.dispatchExternalCommand("PAUSE");
                        break;
                    case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                    case KeyEvent.KEYCODE_HEADSETHOOK:
                        MainActivity.dispatchExternalCommand("TOGGLE");
                        break;
                    case KeyEvent.KEYCODE_MEDIA_NEXT:
                        MainActivity.dispatchExternalCommand("NEXT");
                        break;
                    case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                        MainActivity.dispatchExternalCommand("PREV");
                        break;
                    case KeyEvent.KEYCODE_MEDIA_STOP:
                        MainActivity.dispatchExternalCommand("STOP");
                        break;
                }
            }
        }
    }
}
