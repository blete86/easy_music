package com.easymusic.app;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AlphaAnimation;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_AUDIO_PERMISSION = 1001;
    private static final long AUTO_FULLSCREEN_DELAY_MS = 5000L; // 5 segundos de reproduccion

    private static final int THEME_LOGO_ICONS = 0;      // Iconos estilo logo sin bordes ni recuadros
    private static final int THEME_CLASSIC_BOXED = 1;   // Botones clasicos con recuadro

    private static final String PREFS_NAME = "EasyMusicPrefs";
    private static final String KEY_LAST_KEY = "lastSongKey";
    private static final String KEY_LAST_FOLDER = "lastFolder";
    private static final String KEY_THEME_MODE = "themeMode";
    private static final String KEY_AUTO_FULLSCREEN = "autoFullscreen";
    private static final String KEY_SHUFFLE_MODE = "shuffleMode";

    private static WeakReference<MainActivity> activeInstanceRef;

    public static void dispatchExternalCommand(final String cmd) {
        final MainActivity act = (activeInstanceRef != null) ? activeInstanceRef.get() : null;
        if (act == null) return;
        act.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                act.handleMediaCommand(cmd);
            }
        });
    }

    public static void dispatchSeekCommand(final int positionMs) {
        final MainActivity act = (activeInstanceRef != null) ? activeInstanceRef.get() : null;
        if (act == null) return;
        act.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                act.seekToPosition(positionMs);
            }
        });
    }

    public static class Song {
        public final String uniqueKey;
        public final String title;
        public final String artist;
        public final String path;
        public final Uri contentUri;
        public final String folderName;
        public final String folderPath;

        public Song(String uniqueKey, String title, String artist, String path, Uri contentUri, String folderName, String folderPath) {
            this.uniqueKey = uniqueKey;
            this.title = title;
            this.artist = artist;
            this.path = path;
            this.contentUri = contentUri;
            this.folderName = folderName;
            this.folderPath = folderPath;
        }
    }

    private static class BrowserItem {
        final boolean isFolder;
        final String title;
        final String subtitle;
        final String folderPath;
        final int songIndexInPlaylist;

        BrowserItem(boolean isFolder, String title, String subtitle, String folderPath, int songIndexInPlaylist) {
            this.isFolder = isFolder;
            this.title = title;
            this.subtitle = subtitle;
            this.folderPath = folderPath;
            this.songIndexInPlaylist = songIndexInPlaylist;
        }
    }

    private MediaPlayer mediaPlayer;
    private AudioManager audioManager;
    private ComponentName legacyMediaButtonComponent;
    private Object modernMediaSessionBridge;

    private final List<Song> allSongs = new ArrayList<Song>();
    private final List<Song> activePlaylist = new ArrayList<Song>();
    private final Map<String, List<Song>> songsByFolder = new LinkedHashMap<String, List<Song>>();
    private final List<BrowserItem> browserItems = new ArrayList<BrowserItem>();
    private final Random randomGen = new Random();

    private int currentIndex = -1;
    private boolean isPaused = false;
    private boolean isMuted = false;
    private boolean isAudioDucked = false;
    private boolean userSeeking = false;
    private boolean showingFoldersRoot = true;
    private boolean openBrowserAfterPermission = false;

    // Preferencias configurables por el usuario
    private int themeMode = THEME_LOGO_ICONS;
    private boolean autoFullscreenEnabled = true;
    private boolean shuffleEnabled = false;

    // Control de gesto para despertar de pantalla completa con un toque limpio
    private boolean consumingWakeTap = false;
    private String lastStateLabel = "PREPARADO";

    // Vistas Modo Normal
    private TextView txtStatusBadge;
    private TextView txtSongTitle;
    private TextView txtFolderInfo;
    private TextView txtCurrentTime;
    private TextView txtTotalTime;
    private SeekBar seekBar;

    private LinearLayout topIconsCluster;
    private LinearLayout topClassicCluster;
    private LinearLayout transportIconsRow;
    private LinearLayout transportClassicRow;

    private ImageButton imgBtnMute;
    private Button btnMuteClassic;
    private ImageButton imgBtnSettings;

    // Vistas Modo Pantalla Completa + Ecualizador (5s)
    private LinearLayout fullscreenVisualizerOverlay;
    private TextView txtFsBadge;
    private TextView txtFsSongTitle;
    private TextView txtFsSongDetails;
    private TextView txtFsCurrentTime;
    private TextView txtFsTotalTime;
    private SeekBar seekBarFullscreen;
    private EqualizerVisualizerView equalizerView;

    // Vistas Explorador
    private LinearLayout browserOverlay;
    private TextView txtBrowserHeader;
    private ListView listBrowser;
    private BrowserAdapter browserAdapter;

    // Vistas Panel Configuracion
    private LinearLayout settingsOverlay;
    private Button btnSettingTheme;
    private Button btnSettingFullscreen;
    private Button btnSettingShuffle;

    private final Handler uiHandler = new Handler();

    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            updateProgressUI();
            uiHandler.postDelayed(this, 400L);
        }
    };

    private final Runnable autoFullscreenRunnable = new Runnable() {
        @Override
        public void run() {
            enterFullscreenVisualizerMode();
        }
    };

    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                pausePlayback();
            }
        }
    };

    private final AudioManager.OnAudioFocusChangeListener audioFocusListener =
            new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(int focusChange) {
                    if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        pausePlayback();
                    } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                        isAudioDucked = true;
                        applyEffectiveVolume();
                    } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
                        isAudioDucked = false;
                        applyEffectiveVolume();
                    } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                        pausePlayback();
                    }
                }
            };

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        activeInstanceRef = new WeakReference<MainActivity>(this);

        // Mantener pantalla encendida permanentemente mientras EasyMusic esta en uso en el coche
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);

        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        setContentView(R.layout.activity_main);

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        setupMediaButtonsAndBluetoothMetadata();

        loadUserSettings();
        bindViews();
        applyVisualTheme();
        updateMuteVisuals();
        updateSettingsButtonsUI();

        IntentFilter noisyFilter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        ApiCompatHelpers.registerNoisyReceiver(this, noisyReceiver, noisyFilter);

        if (ApiCompatHelpers.hasAudioPermission(this)) {
            loadMusicLibrary();
            restoreLastSession();
        } else {
            txtStatusBadge.setText("•  PERMISO DE AUDIO NECESARIO");
            txtSongTitle.setText("Acepta el permiso para leer tu música");
            txtFolderInfo.setText("Pulsa Carpeta o Play si necesitas volver a solicitarlo");
            ApiCompatHelpers.requestAudioPermission(this, REQ_AUDIO_PERMISSION);
        }

        uiHandler.post(progressRunnable);
    }

    private void loadUserSettings() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        themeMode = prefs.getInt(KEY_THEME_MODE, THEME_LOGO_ICONS);
        autoFullscreenEnabled = prefs.getBoolean(KEY_AUTO_FULLSCREEN, true);
        shuffleEnabled = prefs.getBoolean(KEY_SHUFFLE_MODE, false);
    }

    private void saveUserSettings() {
        SharedPreferences.Editor ed = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit();
        ed.putInt(KEY_THEME_MODE, themeMode);
        ed.putBoolean(KEY_AUTO_FULLSCREEN, autoFullscreenEnabled);
        ed.putBoolean(KEY_SHUFFLE_MODE, shuffleEnabled);
        ed.apply();
    }

    @SuppressWarnings("deprecation")
    private void setupMediaButtonsAndBluetoothMetadata() {
        if (Build.VERSION.SDK_INT >= 21) {
            modernMediaSessionBridge = new ApiCompatHelpers.ModernMediaSessionBridge(this);
        } else if (audioManager != null) {
            legacyMediaButtonComponent = new ComponentName(getPackageName(), MediaButtonReceiver.class.getName());
            audioManager.registerMediaButtonEventReceiver(legacyMediaButtonComponent);
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        // Si estamos en el Modo Pantalla Completa con Ecualizador, cualquier pulsacion en pantalla
        // devuelve inmediatamente al Modo Normal con todos los botones sin pulsar nada por accidente.
        if (fullscreenVisualizerOverlay != null
                && fullscreenVisualizerOverlay.getVisibility() == View.VISIBLE) {
            int action = ev.getAction();
            if (action == MotionEvent.ACTION_DOWN) {
                consumingWakeTap = true;
                exitFullscreenVisualizerMode();
                return true;
            }
            return true;
        }

        if (consumingWakeTap) {
            int action = ev.getAction();
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                consumingWakeTap = false;
            }
            return true;
        }

        // En Modo Normal, cada toque reinicia la cuenta atras de 5 segundos para que no cambie mientras interactuas
        int action = ev.getAction();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP) {
            scheduleAutoFullscreenIfEligible();
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_AUDIO_PERMISSION) {
            if (grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                loadMusicLibrary();
                restoreLastSession();
                if (openBrowserAfterPermission) {
                    openBrowserAfterPermission = false;
                    openFolderBrowser();
                }
            } else {
                openBrowserAfterPermission = false;
                txtStatusBadge.setText("•  PERMISO DENEGADO");
                txtSongTitle.setText("Pulsa Carpeta para conceder acceso al audio");
                Toast.makeText(this, "Se necesita permiso de música para mostrar tus canciones", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void handleMediaCommand(String cmd) {
        if ("PLAY".equals(cmd)) {
            playOrResume();
        } else if ("PAUSE".equals(cmd)) {
            pausePlayback();
        } else if ("TOGGLE".equals(cmd)) {
            if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                pausePlayback();
            } else {
                playOrResume();
            }
        } else if ("NEXT".equals(cmd)) {
            playNext();
        } else if ("PREV".equals(cmd)) {
            playPrevious();
        } else if ("STOP".equals(cmd)) {
            stopPlayback();
        }
    }

    private void seekToPosition(int targetMs) {
        if (mediaPlayer != null && targetMs >= 0) {
            try {
                mediaPlayer.seekTo(targetMs);
                updateProgressUI();
                syncModernPlaybackState();
                syncEqualizerState();
            } catch (Exception ignored) {
            }
        }
    }

    private void bindViews() {
        txtStatusBadge = (TextView) findViewById(R.id.txtStatusBadge);
        txtSongTitle = (TextView) findViewById(R.id.txtSongTitle);
        txtFolderInfo = (TextView) findViewById(R.id.txtFolderInfo);
        txtCurrentTime = (TextView) findViewById(R.id.txtCurrentTime);
        txtTotalTime = (TextView) findViewById(R.id.txtTotalTime);
        seekBar = (SeekBar) findViewById(R.id.seekBar);
        txtSongTitle.setSelected(true);

        topIconsCluster = (LinearLayout) findViewById(R.id.topIconsCluster);
        topClassicCluster = (LinearLayout) findViewById(R.id.topClassicCluster);
        transportIconsRow = (LinearLayout) findViewById(R.id.transportIconsRow);
        transportClassicRow = (LinearLayout) findViewById(R.id.transportClassicRow);

        imgBtnMute = (ImageButton) findViewById(R.id.imgBtnMute);
        ImageButton imgBtnFolder = (ImageButton) findViewById(R.id.imgBtnFolder);
        imgBtnSettings = (ImageButton) findViewById(R.id.imgBtnSettings);

        btnMuteClassic = (Button) findViewById(R.id.btnMuteClassic);
        Button btnOpenBrowser = (Button) findViewById(R.id.btnOpenBrowser);

        // Botones de transporte Tema Iconos Logo (sin bordes)
        ImageButton imgBtnPrev = (ImageButton) findViewById(R.id.imgBtnPrev);
        ImageButton imgBtnPlay = (ImageButton) findViewById(R.id.imgBtnPlay);
        ImageButton imgBtnPause = (ImageButton) findViewById(R.id.imgBtnPause);
        ImageButton imgBtnStop = (ImageButton) findViewById(R.id.imgBtnStop);
        ImageButton imgBtnNext = (ImageButton) findViewById(R.id.imgBtnNext);

        // Botones de transporte Tema Clasico (con recuadro)
        Button btnPrev = (Button) findViewById(R.id.btnPrev);
        Button btnPlay = (Button) findViewById(R.id.btnPlay);
        Button btnPause = (Button) findViewById(R.id.btnPause);
        Button btnStop = (Button) findViewById(R.id.btnStop);
        Button btnNext = (Button) findViewById(R.id.btnNext);

        // Pantalla completa + Ecualizador
        fullscreenVisualizerOverlay = (LinearLayout) findViewById(R.id.fullscreenVisualizerOverlay);
        txtFsBadge = (TextView) findViewById(R.id.txtFsBadge);
        txtFsSongTitle = (TextView) findViewById(R.id.txtFsSongTitle);
        txtFsSongDetails = (TextView) findViewById(R.id.txtFsSongDetails);
        txtFsCurrentTime = (TextView) findViewById(R.id.txtFsCurrentTime);
        txtFsTotalTime = (TextView) findViewById(R.id.txtFsTotalTime);
        seekBarFullscreen = (SeekBar) findViewById(R.id.seekBarFullscreen);
        equalizerView = (EqualizerVisualizerView) findViewById(R.id.equalizerView);
        txtFsSongTitle.setSelected(true);

        // Explorador
        browserOverlay = (LinearLayout) findViewById(R.id.browserOverlay);
        txtBrowserHeader = (TextView) findViewById(R.id.txtBrowserHeader);
        listBrowser = (ListView) findViewById(R.id.listBrowser);
        browserAdapter = new BrowserAdapter();
        listBrowser.setAdapter(browserAdapter);

        Button btnAllSongs = (Button) findViewById(R.id.btnAllSongs);
        Button btnFoldersMode = (Button) findViewById(R.id.btnFoldersMode);
        Button btnCloseBrowser = (Button) findViewById(R.id.btnCloseBrowser);

        // Panel Configuracion
        settingsOverlay = (LinearLayout) findViewById(R.id.settingsOverlay);
        Button btnCloseSettings = (Button) findViewById(R.id.btnCloseSettings);
        btnSettingTheme = (Button) findViewById(R.id.btnSettingTheme);
        btnSettingFullscreen = (Button) findViewById(R.id.btnSettingFullscreen);
        btnSettingShuffle = (Button) findViewById(R.id.btnSettingShuffle);
        Button btnSettingRescan = (Button) findViewById(R.id.btnSettingRescan);

        View.OnClickListener playClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ApiCompatHelpers.hasAudioPermission(MainActivity.this)) {
                    ApiCompatHelpers.requestAudioPermission(MainActivity.this, REQ_AUDIO_PERMISSION);
                    return;
                }
                playOrResume();
            }
        };
        imgBtnPlay.setOnClickListener(playClick);
        btnPlay.setOnClickListener(playClick);

        View.OnClickListener pauseClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pausePlayback();
            }
        };
        imgBtnPause.setOnClickListener(pauseClick);
        btnPause.setOnClickListener(pauseClick);

        View.OnClickListener stopClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopPlayback();
            }
        };
        imgBtnStop.setOnClickListener(stopClick);
        btnStop.setOnClickListener(stopClick);

        View.OnClickListener nextClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playNext();
            }
        };
        imgBtnNext.setOnClickListener(nextClick);
        btnNext.setOnClickListener(nextClick);

        View.OnClickListener prevClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playPrevious();
            }
        };
        imgBtnPrev.setOnClickListener(prevClick);
        btnPrev.setOnClickListener(prevClick);

        View.OnClickListener muteClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleMute();
            }
        };
        imgBtnMute.setOnClickListener(muteClick);
        btnMuteClassic.setOnClickListener(muteClick);

        View.OnClickListener folderClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openFolderBrowser();
            }
        };
        imgBtnFolder.setOnClickListener(folderClick);
        btnOpenBrowser.setOnClickListener(folderClick);

        imgBtnSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelAutoFullscreenTimer();
                browserOverlay.setVisibility(View.GONE);
                updateSettingsButtonsUI();
                settingsOverlay.setVisibility(View.VISIBLE);
            }
        });

        btnCloseSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settingsOverlay.setVisibility(View.GONE);
                scheduleAutoFullscreenIfEligible();
            }
        });

        btnSettingTheme.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                themeMode = (themeMode == THEME_LOGO_ICONS) ? THEME_CLASSIC_BOXED : THEME_LOGO_ICONS;
                saveUserSettings();
                applyVisualTheme();
                updateSettingsButtonsUI();
            }
        });

        btnSettingFullscreen.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                autoFullscreenEnabled = !autoFullscreenEnabled;
                saveUserSettings();
                updateSettingsButtonsUI();
                if (!autoFullscreenEnabled) {
                    cancelAutoFullscreenTimer();
                }
            }
        });

        btnSettingShuffle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shuffleEnabled = !shuffleEnabled;
                saveUserSettings();
                updateSettingsButtonsUI();
                refreshCurrentTrackLabels();
            }
        });

        btnSettingRescan.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ApiCompatHelpers.hasAudioPermission(MainActivity.this)) {
                    ApiCompatHelpers.requestAudioPermission(MainActivity.this, REQ_AUDIO_PERMISSION);
                    return;
                }
                loadMusicLibrary();
                restoreLastSession();
                Toast.makeText(MainActivity.this, "Biblioteca actualizada: " + allSongs.size() + " canciones", Toast.LENGTH_SHORT).show();
            }
        });

        btnFoldersMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showFoldersList();
            }
        });

        btnAllSongs.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAllSongsList();
            }
        });

        btnCloseBrowser.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                browserOverlay.setVisibility(View.GONE);
                scheduleAutoFullscreenIfEligible();
            }
        });

        listBrowser.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= browserItems.size()) return;
                BrowserItem item = browserItems.get(position);
                if (item.isFolder) {
                    showSongsInsideFolder(item.folderPath);
                } else {
                    if (item.folderPath != null && songsByFolder.containsKey(item.folderPath)) {
                        activePlaylist.clear();
                        activePlaylist.addAll(songsByFolder.get(item.folderPath));
                    } else {
                        activePlaylist.clear();
                        activePlaylist.addAll(allSongs);
                    }
                    browserOverlay.setVisibility(View.GONE);
                    playSongAtIndex(item.songIndexInPlaylist);
                }
            }
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && mediaPlayer != null) {
                    int duration = safeGetDuration();
                    if (duration > 0) {
                        int targetMs = (int) ((duration * (long) progress) / 1000L);
                        String formatted = formatTime(targetMs);
                        txtCurrentTime.setText(formatted);
                        txtFsCurrentTime.setText(formatted);
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                userSeeking = true;
                cancelAutoFullscreenTimer();
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                if (mediaPlayer != null) {
                    int duration = safeGetDuration();
                    if (duration > 0) {
                        int targetMs = (int) ((duration * (long) bar.getProgress()) / 1000L);
                        seekToPosition(targetMs);
                    }
                }
                userSeeking = false;
                scheduleAutoFullscreenIfEligible();
            }
        });
    }

    private void openFolderBrowser() {
        cancelAutoFullscreenTimer();
        if (!ApiCompatHelpers.hasAudioPermission(this)) {
            openBrowserAfterPermission = true;
            ApiCompatHelpers.requestAudioPermission(this, REQ_AUDIO_PERMISSION);
            return;
        }
        if (allSongs.isEmpty()) {
            loadMusicLibrary();
        }
        settingsOverlay.setVisibility(View.GONE);
        showFoldersList();
        browserOverlay.setVisibility(View.VISIBLE);
    }

    private void applyVisualTheme() {
        if (themeMode == THEME_LOGO_ICONS) {
            topIconsCluster.setVisibility(View.VISIBLE);
            topClassicCluster.setVisibility(View.GONE);
            transportIconsRow.setVisibility(View.VISIBLE);
            transportClassicRow.setVisibility(View.GONE);
            imgBtnSettings.setBackgroundResource(R.drawable.bg_icon_borderless);
        } else {
            topIconsCluster.setVisibility(View.GONE);
            topClassicCluster.setVisibility(View.VISIBLE);
            transportIconsRow.setVisibility(View.GONE);
            transportClassicRow.setVisibility(View.VISIBLE);
            imgBtnSettings.setBackgroundResource(R.drawable.btn_nav);
        }
    }

    private void updateSettingsButtonsUI() {
        if (themeMode == THEME_LOGO_ICONS) {
            btnSettingTheme.setText("ICONOS SIN BORDES");
            btnSettingTheme.setBackgroundResource(R.drawable.btn_toggle_on);
            btnSettingTheme.setTextColor(0xFF031D15);
        } else {
            btnSettingTheme.setText("CON RECUADRO");
            btnSettingTheme.setBackgroundResource(R.drawable.btn_toggle_off);
            btnSettingTheme.setTextColor(0xFF00E5FF);
        }

        if (autoFullscreenEnabled) {
            btnSettingFullscreen.setText("ACTIVADO (5 s)");
            btnSettingFullscreen.setBackgroundResource(R.drawable.btn_toggle_on);
            btnSettingFullscreen.setTextColor(0xFF031D15);
        } else {
            btnSettingFullscreen.setText("DESACTIVADO");
            btnSettingFullscreen.setBackgroundResource(R.drawable.btn_toggle_off);
            btnSettingFullscreen.setTextColor(0xFFE2F8FF);
        }

        if (shuffleEnabled) {
            btnSettingShuffle.setText("ACTIVADO");
            btnSettingShuffle.setBackgroundResource(R.drawable.btn_toggle_on);
            btnSettingShuffle.setTextColor(0xFF031D15);
        } else {
            btnSettingShuffle.setText("DESACTIVADO");
            btnSettingShuffle.setBackgroundResource(R.drawable.btn_toggle_off);
            btnSettingShuffle.setTextColor(0xFFE2F8FF);
        }
    }

    private void toggleMute() {
        isMuted = !isMuted;
        applyEffectiveVolume();
        updateMuteVisuals();
        refreshCurrentTrackLabels();
        syncEqualizerState();
    }

    private void applyEffectiveVolume() {
        if (mediaPlayer == null) return;
        try {
            if (isMuted) {
                mediaPlayer.setVolume(0.0f, 0.0f);
            } else if (isAudioDucked) {
                mediaPlayer.setVolume(0.25f, 0.25f);
            } else {
                mediaPlayer.setVolume(1.0f, 1.0f);
            }
        } catch (Exception ignored) {
        }
    }

    private void updateMuteVisuals() {
        if (isMuted) {
            imgBtnMute.setImageResource(R.drawable.ic_ctrl_mute_on);
            btnMuteClassic.setBackgroundResource(R.drawable.btn_mute_active);
            btnMuteClassic.setText("MUTE\nACTIVO");
            btnMuteClassic.setTextColor(0xFFFFD4DC);
        } else {
            imgBtnMute.setImageResource(R.drawable.ic_ctrl_mute_off);
            btnMuteClassic.setBackgroundResource(R.drawable.btn_nav);
            btnMuteClassic.setText("MUTE");
            btnMuteClassic.setTextColor(0xFF00E5FF);
        }
    }

    private void cancelAutoFullscreenTimer() {
        uiHandler.removeCallbacks(autoFullscreenRunnable);
    }

    private void scheduleAutoFullscreenIfEligible() {
        cancelAutoFullscreenTimer();
        if (!autoFullscreenEnabled) return;
        if (userSeeking) return;
        if (mediaPlayer == null || !mediaPlayer.isPlaying()) return;
        if (browserOverlay != null && browserOverlay.getVisibility() == View.VISIBLE) return;
        if (settingsOverlay != null && settingsOverlay.getVisibility() == View.VISIBLE) return;
        if (fullscreenVisualizerOverlay != null && fullscreenVisualizerOverlay.getVisibility() == View.VISIBLE) return;

        uiHandler.postDelayed(autoFullscreenRunnable, AUTO_FULLSCREEN_DELAY_MS);
    }

    private void enterFullscreenVisualizerMode() {
        if (!autoFullscreenEnabled) return;
        if (mediaPlayer == null || !mediaPlayer.isPlaying()) return;
        if (browserOverlay.getVisibility() == View.VISIBLE || settingsOverlay.getVisibility() == View.VISIBLE) return;
        if (fullscreenVisualizerOverlay.getVisibility() == View.VISIBLE) return;

        refreshCurrentTrackLabels();
        updateProgressUI();

        fullscreenVisualizerOverlay.setVisibility(View.VISIBLE);
        AlphaAnimation fadeIn = new AlphaAnimation(0.0f, 1.0f);
        fadeIn.setDuration(260L);
        fullscreenVisualizerOverlay.startAnimation(fadeIn);

        txtFsSongTitle.setSelected(true);
        ApiCompatHelpers.setImmersiveSystemUi(this, true);
        syncEqualizerState();
    }

    private void exitFullscreenVisualizerMode() {
        cancelAutoFullscreenTimer();
        if (fullscreenVisualizerOverlay != null && fullscreenVisualizerOverlay.getVisibility() == View.VISIBLE) {
            fullscreenVisualizerOverlay.clearAnimation();
            fullscreenVisualizerOverlay.setVisibility(View.GONE);
            ApiCompatHelpers.setImmersiveSystemUi(this, false);
            txtSongTitle.setSelected(true);
        }
        scheduleAutoFullscreenIfEligible();
    }

    private void syncEqualizerState() {
        if (equalizerView == null) return;
        boolean playing = (mediaPlayer != null && mediaPlayer.isPlaying());
        int seed = 1337;
        if (currentIndex >= 0 && currentIndex < activePlaylist.size()) {
            Song s = activePlaylist.get(currentIndex);
            seed = (s.title != null ? s.title.hashCode() : 1337);
        }
        equalizerView.updatePlaybackState(playing, isMuted, safeGetCurrentPosition(), seed);
    }

    @SuppressWarnings("deprecation")
    private void loadMusicLibrary() {
        allSongs.clear();
        songsByFolder.clear();
        Set<String> seenPaths = new HashSet<String>();

        try {
            ContentResolver resolver = getContentResolver();
            String[] projection = {
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.DATA,
                    MediaStore.Audio.Media.DISPLAY_NAME,
                    MediaStore.Audio.Media.IS_MUSIC
            };
            Cursor cursor = resolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC"
            );
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    long id = cursor.getLong(0);
                    String rawTitle = cursor.getString(1);
                    String artist = cursor.getString(2);
                    String dataPath = cursor.getString(3);
                    String displayName = cursor.getString(4);
                    int isMusic = cursor.getInt(5);

                    if (isMusic == 0) continue;

                    String checkName = (displayName != null && displayName.length() > 0)
                            ? displayName
                            : (dataPath != null ? new File(dataPath).getName() : "");
                    if (checkName.length() > 0 && !isSupportedAudio(checkName)) continue;

                    if (Build.VERSION.SDK_INT < 29 && dataPath != null) {
                        File f = new File(dataPath);
                        if (!f.exists()) continue;
                    }

                    Uri contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
                    String dedupKey = (dataPath != null && dataPath.length() > 0) ? dataPath : contentUri.toString();

                    if (seenPaths.add(dedupKey)) {
                        String fallbackName = checkName.length() > 0 ? checkName : ("Pista " + id);
                        String title = cleanDisplayTitle(rawTitle, fallbackName);
                        String folderPath = extractFolderPath(dataPath);
                        String folderName = extractFolderName(folderPath);
                        String cleanArtist = (artist != null && !"<unknown>".equalsIgnoreCase(artist.trim()))
                                ? artist.trim() : "";

                        allSongs.add(new Song(dedupKey, title, cleanArtist, dataPath, contentUri, folderName, folderPath));
                    }
                }
                cursor.close();
            }
        } catch (Exception ignored) {
        }

        if (Build.VERSION.SDK_INT < 29) {
            String[] candidateRoots = new String[]{
                    Environment.getExternalStorageDirectory().getAbsolutePath(),
                    "/storage/extSdCard",
                    "/mnt/extSdCard",
                    "/storage/sdcard0",
                    "/storage/sdcard1"
            };
            for (String rootPath : candidateRoots) {
                File root = new File(rootPath);
                if (root.exists() && root.isDirectory() && root.canRead()) {
                    scanDirectorySafe(root, seenPaths, 0);
                }
            }
        }

        Collections.sort(allSongs, new Comparator<Song>() {
            @Override
            public int compare(Song a, Song b) {
                int cmpFolder = a.folderName.compareToIgnoreCase(b.folderName);
                if (cmpFolder != 0) return cmpFolder;
                return a.title.compareToIgnoreCase(b.title);
            }
        });

        for (Song s : allSongs) {
            List<Song> bucket = songsByFolder.get(s.folderPath);
            if (bucket == null) {
                bucket = new ArrayList<Song>();
                songsByFolder.put(s.folderPath, bucket);
            }
            bucket.add(s);
        }

        activePlaylist.clear();
        activePlaylist.addAll(allSongs);

        if (allSongs.isEmpty()) {
            txtStatusBadge.setText("•  SIN ARCHIVOS DE AUDIO");
            txtSongTitle.setText("Copia canciones MP3 a la memoria o microSD");
            txtFolderInfo.setText("Formatos soportados: MP3, M4A, AAC, OGG, WAV, FLAC");
        } else {
            txtStatusBadge.setText("•  " + allSongs.size() + " CANCIONES LISTAS");
        }
    }

    private String extractFolderPath(String dataPath) {
        if (dataPath == null || dataPath.length() == 0) return "/Music";
        File parent = new File(dataPath).getParentFile();
        return (parent != null) ? parent.getAbsolutePath() : "/Music";
    }

    private String extractFolderName(String folderPath) {
        if (folderPath == null || folderPath.length() == 0 || "/".equals(folderPath)) return "Música";
        String name = new File(folderPath).getName();
        return (name != null && name.length() > 0) ? name : "Música";
    }

    private void scanDirectorySafe(File dir, Set<String> seenPaths, int depth) {
        if (depth > 5) return;
        String dirName = dir.getName();
        if (dirName.startsWith(".") || "Android".equalsIgnoreCase(dirName)) return;

        File[] files = dir.listFiles();
        if (files == null) return;

        for (File f : files) {
            if (f.isDirectory()) {
                String lower = f.getName().toLowerCase(Locale.ROOT);
                if ("notifications".equals(lower) || "ringtones".equals(lower) || "alarms".equals(lower)) {
                    continue;
                }
                scanDirectorySafe(f, seenPaths, depth + 1);
            } else if (f.isFile() && f.length() > 40 * 1024 && isSupportedAudio(f.getName())) {
                String abs = f.getAbsolutePath();
                if (seenPaths.add(abs)) {
                    File parent = f.getParentFile();
                    String folderPath = (parent != null) ? parent.getAbsolutePath() : "/";
                    String folderName = (parent != null && parent.getName().length() > 0) ? parent.getName() : "Raíz";
                    String title = cleanDisplayTitle(null, f.getName());
                    allSongs.add(new Song(abs, title, "", abs, null, folderName, folderPath));
                }
            }
        }
    }

    private boolean isSupportedAudio(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        return lower.endsWith(".mp3")
                || lower.endsWith(".m4a")
                || lower.endsWith(".aac")
                || lower.endsWith(".ogg")
                || lower.endsWith(".wav")
                || lower.endsWith(".flac");
    }

    private String cleanDisplayTitle(String mediaTitle, String fileName) {
        if (mediaTitle != null && mediaTitle.trim().length() > 0) {
            return mediaTitle.trim();
        }
        int dot = fileName.lastIndexOf('.');
        return (dot > 0) ? fileName.substring(0, dot) : fileName;
    }

    private void restoreLastSession() {
        if (allSongs.isEmpty()) return;

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String lastFolder = prefs.getString(KEY_LAST_FOLDER, null);
        String lastKey = prefs.getString(KEY_LAST_KEY, null);

        if (lastFolder != null && songsByFolder.containsKey(lastFolder)) {
            activePlaylist.clear();
            activePlaylist.addAll(songsByFolder.get(lastFolder));
        }

        int foundIdx = 0;
        if (lastKey != null) {
            for (int i = 0; i < activePlaylist.size(); i++) {
                if (lastKey.equals(activePlaylist.get(i).uniqueKey)) {
                    foundIdx = i;
                    break;
                }
            }
        }
        currentIndex = foundIdx;
        updateTrackLabels(activePlaylist.get(currentIndex), "PREPARADO");
    }

    private void saveLastSession(Song song) {
        if (song == null) return;
        SharedPreferences.Editor editor = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit();
        editor.putString(KEY_LAST_KEY, song.uniqueKey);
        editor.putString(KEY_LAST_FOLDER, song.folderPath);
        editor.apply();
    }

    private void showFoldersList() {
        showingFoldersRoot = true;
        browserItems.clear();
        txtBrowserHeader.setText("EasyMusic • Carpetas (" + songsByFolder.size() + ")");

        for (Map.Entry<String, List<Song>> entry : songsByFolder.entrySet()) {
            List<Song> list = entry.getValue();
            if (list.isEmpty()) continue;
            String folderName = list.get(0).folderName;
            String countLabel = list.size() + (list.size() == 1 ? " canción" : " canciones") + "  •  " + entry.getKey();
            browserItems.add(new BrowserItem(true, folderName, countLabel, entry.getKey(), -1));
        }
        browserAdapter.notifyDataSetChanged();
    }

    private void showSongsInsideFolder(String folderPath) {
        List<Song> list = songsByFolder.get(folderPath);
        if (list == null || list.isEmpty()) return;

        showingFoldersRoot = false;
        browserItems.clear();
        txtBrowserHeader.setText("Carpeta: " + list.get(0).folderName + " (" + list.size() + ")");

        for (int i = 0; i < list.size(); i++) {
            Song s = list.get(i);
            String sub = (s.artist.length() > 0) ? s.artist : s.folderName;
            browserItems.add(new BrowserItem(false, (i + 1) + ". " + s.title, sub, folderPath, i));
        }
        browserAdapter.notifyDataSetChanged();
        listBrowser.setSelection(0);
    }

    private void showAllSongsList() {
        showingFoldersRoot = false;
        browserItems.clear();
        txtBrowserHeader.setText("EasyMusic • Todas (" + allSongs.size() + ")");

        for (int i = 0; i < allSongs.size(); i++) {
            Song s = allSongs.get(i);
            String sub = s.folderName + (s.artist.length() > 0 ? "  •  " + s.artist : "");
            browserItems.add(new BrowserItem(false, (i + 1) + ". " + s.title, sub, null, i));
        }
        browserAdapter.notifyDataSetChanged();
        listBrowser.setSelection(0);
    }

    private void playOrResume() {
        if (activePlaylist.isEmpty()) {
            loadMusicLibrary();
            if (activePlaylist.isEmpty()) {
                Toast.makeText(this, "No se encontraron canciones en el dispositivo", Toast.LENGTH_SHORT).show();
                return;
            }
        }

        if (mediaPlayer != null && isPaused) {
            if (requestAudioFocus()) {
                try {
                    mediaPlayer.start();
                    isPaused = false;
                    applyEffectiveVolume();
                    if (currentIndex >= 0 && currentIndex < activePlaylist.size()) {
                        updateTrackLabels(activePlaylist.get(currentIndex), "REPRODUCIENDO");
                    }
                    syncModernPlaybackState();
                    syncEqualizerState();
                    scheduleAutoFullscreenIfEligible();
                    return;
                } catch (Exception ignored) {
                }
            }
        }

        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
            scheduleAutoFullscreenIfEligible();
            return;
        }

        if (currentIndex < 0 || currentIndex >= activePlaylist.size()) {
            currentIndex = 0;
        }
        playSongAtIndex(currentIndex);
    }

    @SuppressWarnings("deprecation")
    private void playSongAtIndex(int index) {
        if (activePlaylist.isEmpty()) return;
        if (index < 0) index = activePlaylist.size() - 1;
        if (index >= activePlaylist.size()) index = 0;

        currentIndex = index;
        Song song = activePlaylist.get(currentIndex);

        releaseMediaPlayer();

        if (!requestAudioFocus()) {
            Toast.makeText(this, "Audio ocupado por otra aplicación", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mediaPlayer.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);

            if (Build.VERSION.SDK_INT >= 29 && song.contentUri != null) {
                mediaPlayer.setDataSource(getApplicationContext(), song.contentUri);
            } else if (song.path != null && song.path.length() > 0) {
                mediaPlayer.setDataSource(song.path);
            } else if (song.contentUri != null) {
                mediaPlayer.setDataSource(getApplicationContext(), song.contentUri);
            }

            mediaPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mp) {
                    playNext();
                }
            });
            mediaPlayer.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    Toast.makeText(MainActivity.this, "Archivo no compatible, pasando al siguiente", Toast.LENGTH_SHORT).show();
                    playNext();
                    return true;
                }
            });
            mediaPlayer.prepare();
            applyEffectiveVolume();
            mediaPlayer.start();

            isPaused = false;
            saveLastSession(song);
            int durationMs = safeGetDuration();
            updateTrackLabels(song, "REPRODUCIENDO");
            String totalFormatted = formatTime(durationMs);
            txtTotalTime.setText(totalFormatted);
            txtFsTotalTime.setText(totalFormatted);
            updateProgressUI();

            syncModernMetadata(song, durationMs);
            syncModernPlaybackState();
            syncEqualizerState();
            scheduleAutoFullscreenIfEligible();
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo reproducir: " + song.title, Toast.LENGTH_SHORT).show();
        }
    }

    private void pausePlayback() {
        cancelAutoFullscreenTimer();
        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
            try {
                mediaPlayer.pause();
                isPaused = true;
                if (currentIndex >= 0 && currentIndex < activePlaylist.size()) {
                    updateTrackLabels(activePlaylist.get(currentIndex), "EN PAUSA");
                }
                syncModernPlaybackState();
                syncEqualizerState();
            } catch (Exception ignored) {
            }
        }
    }

    private void stopPlayback() {
        cancelAutoFullscreenTimer();
        if (fullscreenVisualizerOverlay != null && fullscreenVisualizerOverlay.getVisibility() == View.VISIBLE) {
            exitFullscreenVisualizerMode();
        }
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) {
                    mediaPlayer.stop();
                }
            } catch (Exception ignored) {
            }
            releaseMediaPlayer();
        }
        isPaused = false;
        seekBar.setProgress(0);
        seekBarFullscreen.setProgress(0);
        txtCurrentTime.setText("00:00");
        txtFsCurrentTime.setText("00:00");
        if (currentIndex >= 0 && currentIndex < activePlaylist.size()) {
            updateTrackLabels(activePlaylist.get(currentIndex), "DETENIDO");
        } else {
            txtStatusBadge.setText("•  DETENIDO");
        }
        syncModernPlaybackState();
        syncEqualizerState();
    }

    private void playNext() {
        if (activePlaylist.isEmpty()) return;
        int nextIdx;
        if (shuffleEnabled && activePlaylist.size() > 1) {
            nextIdx = randomGen.nextInt(activePlaylist.size() - 1);
            if (nextIdx >= currentIndex) {
                nextIdx++;
            }
        } else {
            nextIdx = (currentIndex + 1) % activePlaylist.size();
        }
        playSongAtIndex(nextIdx);
    }

    private void playPrevious() {
        if (activePlaylist.isEmpty()) return;
        if (mediaPlayer != null && safeGetCurrentPosition() > 4000) {
            seekToPosition(0);
            scheduleAutoFullscreenIfEligible();
            return;
        }
        int prevIdx = (currentIndex - 1 + activePlaylist.size()) % activePlaylist.size();
        playSongAtIndex(prevIdx);
    }

    private void syncModernMetadata(Song song, int durationMs) {
        if (Build.VERSION.SDK_INT >= 21 && modernMediaSessionBridge != null && song != null) {
            ((ApiCompatHelpers.ModernMediaSessionBridge) modernMediaSessionBridge)
                    .updateMetadata(song.title, song.artist, song.folderName, durationMs);
        }
    }

    private void syncModernPlaybackState() {
        if (Build.VERSION.SDK_INT >= 21 && modernMediaSessionBridge != null) {
            boolean playing = (mediaPlayer != null && mediaPlayer.isPlaying());
            ((ApiCompatHelpers.ModernMediaSessionBridge) modernMediaSessionBridge)
                    .updatePlaybackState(playing, isPaused, safeGetCurrentPosition());
        }
    }

    private void refreshCurrentTrackLabels() {
        if (currentIndex >= 0 && currentIndex < activePlaylist.size()) {
            updateTrackLabels(activePlaylist.get(currentIndex), lastStateLabel);
        }
    }

    private void updateTrackLabels(Song song, String stateText) {
        if (song == null) return;
        lastStateLabel = stateText;

        String trackCounter = (currentIndex + 1) + "/" + activePlaylist.size();
        StringBuilder badge = new StringBuilder("•  ");
        if (isMuted) {
            badge.append("SILENCIADO  •  ");
        }
        badge.append(stateText).append(" (").append(trackCounter).append(")");
        if (shuffleEnabled) {
            badge.append("  •  ALEAT.");
        }

        txtStatusBadge.setText(badge.toString());
        txtStatusBadge.setTextColor(isMuted ? 0xFFFF6B8A : 0xFF00E5FF);

        txtSongTitle.setText(song.title);
        String extra = song.artist.length() > 0
                ? (song.artist + "  •  Carpeta: " + song.folderName)
                : ("Carpeta: " + song.folderName);
        txtFolderInfo.setText(extra);

        // Sincronizar textos de Pantalla Completa
        String fsHeader = isMuted
                ? ("EASYMUSIC  •  SILENCIADO  •  PISTA " + trackCounter)
                : ("EASYMUSIC  •  " + stateText + "  •  PISTA " + trackCounter);
        txtFsBadge.setText(fsHeader);
        txtFsBadge.setTextColor(isMuted ? 0xFFFF6B8A : 0xFF10E87B);
        txtFsSongTitle.setText(song.title);
        txtFsSongDetails.setText(extra);
    }

    private void updateProgressUI() {
        if (mediaPlayer != null && !userSeeking) {
            if (mediaPlayer.isPlaying() || isPaused) {
                int pos = safeGetCurrentPosition();
                int dur = safeGetDuration();
                String posStr = formatTime(pos);
                txtCurrentTime.setText(posStr);
                txtFsCurrentTime.setText(posStr);
                if (dur > 0) {
                    String durStr = formatTime(dur);
                    txtTotalTime.setText(durStr);
                    txtFsTotalTime.setText(durStr);
                    int progress = (int) ((pos * 1000L) / dur);
                    seekBar.setProgress(progress);
                    seekBarFullscreen.setProgress(progress);
                }
                if (fullscreenVisualizerOverlay != null
                        && fullscreenVisualizerOverlay.getVisibility() == View.VISIBLE) {
                    syncEqualizerState();
                }
            }
        }
    }

    private int safeGetDuration() {
        try {
            return mediaPlayer != null ? mediaPlayer.getDuration() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private int safeGetCurrentPosition() {
        try {
            return mediaPlayer != null ? mediaPlayer.getCurrentPosition() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private String formatTime(int millis) {
        if (millis <= 0) return "00:00";
        int totalSeconds = millis / 1000;
        int minutes = totalSeconds / 60;
        int seconds = totalSeconds % 60;
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    @SuppressWarnings("deprecation")
    private boolean requestAudioFocus() {
        if (audioManager == null) return true;
        int res = audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
        );
        return res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void releaseMediaPlayer() {
        if (mediaPlayer != null) {
            try {
                mediaPlayer.reset();
                mediaPlayer.release();
            } catch (Exception ignored) {
            }
            mediaPlayer = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (fullscreenVisualizerOverlay != null && fullscreenVisualizerOverlay.getVisibility() == View.VISIBLE) {
            exitFullscreenVisualizerMode();
            return;
        }
        if (settingsOverlay != null && settingsOverlay.getVisibility() == View.VISIBLE) {
            settingsOverlay.setVisibility(View.GONE);
            scheduleAutoFullscreenIfEligible();
            return;
        }
        if (browserOverlay != null && browserOverlay.getVisibility() == View.VISIBLE) {
            if (!showingFoldersRoot && songsByFolder.size() > 1) {
                showFoldersList();
            } else {
                browserOverlay.setVisibility(View.GONE);
                scheduleAutoFullscreenIfEligible();
            }
            return;
        }
        super.onBackPressed();
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onDestroy() {
        uiHandler.removeCallbacks(progressRunnable);
        cancelAutoFullscreenTimer();
        try {
            unregisterReceiver(noisyReceiver);
        } catch (Exception ignored) {
        }
        if (audioManager != null) {
            audioManager.abandonAudioFocus(audioFocusListener);
            if (legacyMediaButtonComponent != null && Build.VERSION.SDK_INT < 21) {
                audioManager.unregisterMediaButtonEventReceiver(legacyMediaButtonComponent);
            }
        }
        if (Build.VERSION.SDK_INT >= 21 && modernMediaSessionBridge != null) {
            ((ApiCompatHelpers.ModernMediaSessionBridge) modernMediaSessionBridge).release();
            modernMediaSessionBridge = null;
        }
        releaseMediaPlayer();
        if (activeInstanceRef != null && activeInstanceRef.get() == this) {
            activeInstanceRef.clear();
        }
        super.onDestroy();
    }

    private class BrowserAdapter extends BaseAdapter {
        private final LayoutInflater inflater = LayoutInflater.from(MainActivity.this);

        @Override
        public int getCount() {
            return browserItems.size();
        }

        @Override
        public Object getItem(int position) {
            return browserItems.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                convertView = inflater.inflate(R.layout.item_browser, parent, false);
                holder = new ViewHolder();
                holder.icon = (TextView) convertView.findViewById(R.id.txtItemIcon);
                holder.title = (TextView) convertView.findViewById(R.id.txtItemTitle);
                holder.subtitle = (TextView) convertView.findViewById(R.id.txtItemSubtitle);
                convertView.setTag(holder);
            } else {
                holder = (ViewHolder) convertView.getTag();
            }

            BrowserItem item = browserItems.get(position);
            if (item.isFolder) {
                holder.icon.setText("[ ]");
                holder.icon.setTextColor(0xFF10E87B); // Verde esmeralda para carpetas
            } else {
                holder.icon.setText("♫");
                holder.icon.setTextColor(0xFF00E5FF); // Cian luminoso para canciones
            }
            holder.title.setText(item.title);
            holder.subtitle.setText(item.subtitle);
            return convertView;
        }

        class ViewHolder {
            TextView icon;
            TextView title;
            TextView subtitle;
        }
    }
}
