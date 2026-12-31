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
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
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
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_AUDIO_PERMISSION = 1001;
    private static final String PREFS_NAME = "EasyMusicPrefs";
    private static final String KEY_LAST_KEY = "lastSongKey";
    private static final String KEY_LAST_FOLDER = "lastFolder";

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
    private Object modernMediaSessionBridge; // Instancia de ApiCompatHelpers.ModernMediaSessionBridge en API 21+

    private final List<Song> allSongs = new ArrayList<Song>();
    private final List<Song> activePlaylist = new ArrayList<Song>();
    private final Map<String, List<Song>> songsByFolder = new LinkedHashMap<String, List<Song>>();
    private final List<BrowserItem> browserItems = new ArrayList<BrowserItem>();

    private int currentIndex = -1;
    private boolean isPaused = false;
    private boolean userSeeking = false;
    private boolean showingFoldersRoot = true;
    private boolean openBrowserAfterPermission = false;

    private TextView txtStatusBadge;
    private TextView txtSongTitle;
    private TextView txtFolderInfo;
    private TextView txtCurrentTime;
    private TextView txtTotalTime;
    private SeekBar seekBar;

    private LinearLayout browserOverlay;
    private TextView txtBrowserHeader;
    private ListView listBrowser;
    private BrowserAdapter browserAdapter;

    private final Handler progressHandler = new Handler();
    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            updateProgressUI();
            progressHandler.postDelayed(this, 500);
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
                        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                            mediaPlayer.setVolume(0.25f, 0.25f);
                        }
                    } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
                        if (mediaPlayer != null) {
                            mediaPlayer.setVolume(1.0f, 1.0f);
                        }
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

        // Pantalla permanentemente encendida mientras la app esta abierta en el coche
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);

        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        setContentView(R.layout.activity_main);

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        setupMediaButtonsAndBluetoothMetadata();

        bindViews();

        IntentFilter noisyFilter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        ApiCompatHelpers.registerNoisyReceiver(this, noisyReceiver, noisyFilter);

        if (ApiCompatHelpers.hasAudioPermission(this)) {
            loadMusicLibrary();
            restoreLastSession();
        } else {
            txtStatusBadge.setText("•  PERMISO DE AUDIO NECESARIO");
            txtSongTitle.setText("Acepta el permiso para leer tu música");
            txtFolderInfo.setText("Pulsa CARPETAS o PLAY si necesitas volver a solicitarlo");
            ApiCompatHelpers.requestAudioPermission(this, REQ_AUDIO_PERMISSION);
        }

        progressHandler.post(progressRunnable);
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
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_AUDIO_PERMISSION) {
            if (grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                loadMusicLibrary();
                restoreLastSession();
                if (openBrowserAfterPermission) {
                    openBrowserAfterPermission = false;
                    showFoldersList();
                    browserOverlay.setVisibility(View.VISIBLE);
                }
            } else {
                openBrowserAfterPermission = false;
                txtStatusBadge.setText("•  PERMISO DENEGADO");
                txtSongTitle.setText("Pulsa CARPETAS para conceder acceso al audio");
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

        browserOverlay = (LinearLayout) findViewById(R.id.browserOverlay);
        txtBrowserHeader = (TextView) findViewById(R.id.txtBrowserHeader);
        listBrowser = (ListView) findViewById(R.id.listBrowser);

        browserAdapter = new BrowserAdapter();
        listBrowser.setAdapter(browserAdapter);

        Button btnPrev = (Button) findViewById(R.id.btnPrev);
        Button btnPlay = (Button) findViewById(R.id.btnPlay);
        Button btnPause = (Button) findViewById(R.id.btnPause);
        Button btnStop = (Button) findViewById(R.id.btnStop);
        Button btnNext = (Button) findViewById(R.id.btnNext);
        Button btnOpenBrowser = (Button) findViewById(R.id.btnOpenBrowser);

        Button btnAllSongs = (Button) findViewById(R.id.btnAllSongs);
        Button btnFoldersMode = (Button) findViewById(R.id.btnFoldersMode);
        Button btnCloseBrowser = (Button) findViewById(R.id.btnCloseBrowser);

        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ApiCompatHelpers.hasAudioPermission(MainActivity.this)) {
                    ApiCompatHelpers.requestAudioPermission(MainActivity.this, REQ_AUDIO_PERMISSION);
                    return;
                }
                playOrResume();
            }
        });

        btnPause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pausePlayback();
            }
        });

        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopPlayback();
            }
        });

        btnNext.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playNext();
            }
        });

        btnPrev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playPrevious();
            }
        });

        btnOpenBrowser.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ApiCompatHelpers.hasAudioPermission(MainActivity.this)) {
                    openBrowserAfterPermission = true;
                    ApiCompatHelpers.requestAudioPermission(MainActivity.this, REQ_AUDIO_PERMISSION);
                    return;
                }
                if (allSongs.isEmpty()) {
                    loadMusicLibrary();
                }
                showFoldersList();
                browserOverlay.setVisibility(View.VISIBLE);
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
                        txtCurrentTime.setText(formatTime(targetMs));
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                userSeeking = true;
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
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void loadMusicLibrary() {
        allSongs.clear();
        songsByFolder.clear();
        Set<String> seenPaths = new HashSet<String>();

        // 1. Consulta a MediaStore usando ContentUris (funciona en Android 4.1 y cumple Scoped Storage en Android 10-16+)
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

                    // En Android antiguos (< 29) comprobamos que el archivo fisico siga existiendo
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

        // 2. Escaneo directo de almacenamiento local y tarjeta microSD extSdCard (muy util en Samsung GT-I8260
        // cuando se copian MP3 nuevos y el indexador antiguo de Jelly Bean aun no ha pasado).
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
                    if (currentIndex >= 0 && currentIndex < activePlaylist.size()) {
                        updateTrackLabels(activePlaylist.get(currentIndex), "REPRODUCIENDO");
                    }
                    syncModernPlaybackState();
                    return;
                } catch (Exception ignored) {
                }
            }
        }

        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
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

            // En Android moderno (API 29+) priorizamos ContentUri para cumplir Scoped Storage;
            // en Android 4.1+ usamos ruta directa o ContentUri indistintamente.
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
            mediaPlayer.start();

            isPaused = false;
            saveLastSession(song);
            int durationMs = safeGetDuration();
            updateTrackLabels(song, "REPRODUCIENDO");
            txtTotalTime.setText(formatTime(durationMs));
            updateProgressUI();

            syncModernMetadata(song, durationMs);
            syncModernPlaybackState();
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo reproducir: " + song.title, Toast.LENGTH_SHORT).show();
        }
    }

    private void pausePlayback() {
        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
            try {
                mediaPlayer.pause();
                isPaused = true;
                if (currentIndex >= 0 && currentIndex < activePlaylist.size()) {
                    updateTrackLabels(activePlaylist.get(currentIndex), "EN PAUSA");
                }
                syncModernPlaybackState();
            } catch (Exception ignored) {
            }
        }
    }

    private void stopPlayback() {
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
        txtCurrentTime.setText("00:00");
        if (currentIndex >= 0 && currentIndex < activePlaylist.size()) {
            updateTrackLabels(activePlaylist.get(currentIndex), "DETENIDO");
        } else {
            txtStatusBadge.setText("•  DETENIDO");
        }
        syncModernPlaybackState();
    }

    private void playNext() {
        if (activePlaylist.isEmpty()) return;
        int nextIdx = (currentIndex + 1) % activePlaylist.size();
        playSongAtIndex(nextIdx);
    }

    private void playPrevious() {
        if (activePlaylist.isEmpty()) return;
        if (mediaPlayer != null && safeGetCurrentPosition() > 4000) {
            seekToPosition(0);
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

    private void updateTrackLabels(Song song, String stateText) {
        String trackCounter = (currentIndex + 1) + " / " + activePlaylist.size();
        txtStatusBadge.setText("•  " + stateText + "  (" + trackCounter + ")");
        txtSongTitle.setText(song.title);
        String extra = song.artist.length() > 0
                ? (song.folderName + "  •  " + song.artist)
                : ("Carpeta: " + song.folderName);
        txtFolderInfo.setText(extra);
    }

    private void updateProgressUI() {
        if (mediaPlayer != null && !userSeeking) {
            if (mediaPlayer.isPlaying() || isPaused) {
                int pos = safeGetCurrentPosition();
                int dur = safeGetDuration();
                txtCurrentTime.setText(formatTime(pos));
                if (dur > 0) {
                    txtTotalTime.setText(formatTime(dur));
                    int progress = (int) ((pos * 1000L) / dur);
                    seekBar.setProgress(progress);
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
        if (browserOverlay != null && browserOverlay.getVisibility() == View.VISIBLE) {
            if (!showingFoldersRoot && songsByFolder.size() > 1) {
                showFoldersList();
            } else {
                browserOverlay.setVisibility(View.GONE);
            }
            return;
        }
        super.onBackPressed();
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onDestroy() {
        progressHandler.removeCallbacks(progressRunnable);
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
                holder.icon.setTextColor(0xFFFBBF24);
            } else {
                holder.icon.setText("♫");
                holder.icon.setTextColor(0xFF00E5FF);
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
