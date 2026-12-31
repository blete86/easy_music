package com.easymusic.app;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;

public final class ApiCompatHelpers {

    private ApiCompatHelpers() {}

    public static String getRequiredAudioPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            return "android.permission.READ_MEDIA_AUDIO";
        }
        return "android.permission.READ_EXTERNAL_STORAGE";
    }

    public static boolean hasAudioPermission(Activity activity) {
        if (Build.VERSION.SDK_INT < 23) {
            return true;
        }
        return Api23Impl.hasPermission(activity, getRequiredAudioPermission());
    }

    public static void requestAudioPermission(Activity activity, int requestCode) {
        if (Build.VERSION.SDK_INT >= 23) {
            Api23Impl.requestPermission(activity, getRequiredAudioPermission(), requestCode);
        }
    }

    public static void registerNoisyReceiver(Context context, BroadcastReceiver receiver, IntentFilter filter) {
        if (Build.VERSION.SDK_INT >= 33) {
            Api33Impl.registerNotExported(context, receiver, filter);
        } else {
            context.registerReceiver(receiver, filter);
        }
    }


    public static void setImmersiveSystemUi(Activity activity, boolean immersive) {
        if (Build.VERSION.SDK_INT >= 19) {
            Api19Impl.applyImmersive(activity, immersive);
        }
    }

    @TargetApi(19)
    private static final class Api19Impl {
        static void applyImmersive(Activity activity, boolean immersive) {
            android.view.View decor = activity.getWindow().getDecorView();
            if (decor == null) return;
            if (immersive) {
                decor.setSystemUiVisibility(
                        android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                        | android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                );
            } else {
                decor.setSystemUiVisibility(android.view.View.SYSTEM_UI_FLAG_VISIBLE);
            }
        }
    }

    @TargetApi(23)
    private static final class Api23Impl {
        static boolean hasPermission(Activity activity, String perm) {
            return activity.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
        }

        static void requestPermission(Activity activity, String perm, int reqCode) {
            activity.requestPermissions(new String[]{perm}, reqCode);
        }
    }

    @TargetApi(33)
    private static final class Api33Impl {
        static void registerNotExported(Context context, BroadcastReceiver receiver, IntentFilter filter) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        }
    }

    @TargetApi(21)
    public static final class ModernMediaSessionBridge {
        private final MediaSession session;

        public ModernMediaSessionBridge(Context context) {
            session = new MediaSession(context, "EasyMusic");
            session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                    | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
            session.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    MainActivity.dispatchExternalCommand("PLAY");
                }

                @Override
                public void onPause() {
                    MainActivity.dispatchExternalCommand("PAUSE");
                }

                @Override
                public void onSkipToNext() {
                    MainActivity.dispatchExternalCommand("NEXT");
                }

                @Override
                public void onSkipToPrevious() {
                    MainActivity.dispatchExternalCommand("PREV");
                }

                @Override
                public void onStop() {
                    MainActivity.dispatchExternalCommand("STOP");
                }

                @Override
                public void onSeekTo(long pos) {
                    MainActivity.dispatchSeekCommand((int) pos);
                }
            });
            session.setActive(true);
        }

        public void updateMetadata(String title, String artist, String folder, long durationMs) {
            String displayArtist = (artist != null && artist.length() > 0) ? artist : folder;
            MediaMetadata metadata = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title != null ? title : "")
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, displayArtist != null ? displayArtist : "EasyMusic")
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs > 0 ? durationMs : 0L)
                    .build();
            session.setMetadata(metadata);
        }

        public void updatePlaybackState(boolean isPlaying, boolean isPaused, long positionMs) {
            int state;
            if (isPlaying) {
                state = PlaybackState.STATE_PLAYING;
            } else if (isPaused) {
                state = PlaybackState.STATE_PAUSED;
            } else {
                state = PlaybackState.STATE_STOPPED;
            }
            long actions = PlaybackState.ACTION_PLAY
                    | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_STOP
                    | PlaybackState.ACTION_SEEK_TO;

            PlaybackState pbState = new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(state, positionMs >= 0 ? positionMs : 0L, isPlaying ? 1.0f : 0.0f)
                    .build();
            session.setPlaybackState(pbState);
        }

        public void release() {
            try {
                session.setActive(false);
                session.release();
            } catch (Exception ignored) {
            }
        }
    }
}
