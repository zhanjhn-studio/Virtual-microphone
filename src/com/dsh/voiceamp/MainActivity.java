package com.dsh.voiceamp;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_MIC = 101;
    private static final int REQ_PICK = 102;

    private static final int COL_BG = 0xFF0F1115;
    private static final int COL_CARD = 0xFF151A23;
    private static final int COL_LINE = 0xFF232A36;
    private static final int COL_TEXT = 0xFFE8ECF3;
    private static final int COL_DIM = 0xFF8A93A5;
    private static final int COL_BLUE = 0xFF2F7CF6;
    private static final int COL_RED = 0xFFE5484D;
    private static final int COL_GREEN = 0xFF3DDC84;
    private static final int COL_AMBER = 0xFFFFB74D;

    private TextView statusView;
    private TextView levelView;
    private TextView volLabel;
    private TextView sysVolView;
    private Button toggleBtn;
    private MeterView meter;
    private SeekBar volBar;
    private Handler ui = new Handler(Looper.getMainLooper());
    private AudioManager am;

    private volatile boolean running;
    private volatile float gainVol = 1f;
    private volatile float levelRms;
    private Thread audioThread;
    private AudioRecord record;
    private AudioTrack track;
    private AcousticEchoCanceler aec;
    private NoiseSuppressor ns;
    private AutomaticGainControl agc;
    private int sampleRate = 48000;
    private int chunkFrames;
    private volatile boolean denoise = true;
    private volatile boolean afc = true;
    private TextView afcView;
    private VoiceDsp dsp;

    private LinearLayout soundsBox;
    private final List<MediaPlayer> players = new ArrayList<MediaPlayer>();
    private File soundsDir;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        soundsDir = new File(getFilesDir(), "sounds");
        if (!soundsDir.exists()) {
            soundsDir.mkdirs();
        }
        buildUi();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setStatus("正在申请麦克风权限…");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        } else {
            setStatus("就绪 · 点「开始」把麦克风声音实时放出来");
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_MIC) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
                setStatus("就绪 · 点「开始」把麦克风声音实时放出来");
            } else {
                setStatus("没有麦克风权限，无法收音。请到 设置 → 应用 → 实时扩音器 里打开权限后重进。");
            }
        }
    }

    // ---------------- UI ----------------

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView label(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), dp(16), dp(16), dp(16));
        GradientDrawable g = round(COL_CARD, 18);
        g.setStroke(dp(1), COL_LINE);
        l.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        l.setLayoutParams(lp);
        return l;
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(COL_BG);
        sv.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(24), dp(16), dp(32));
        sv.addView(root);
        setContentView(sv);

        TextView title = label("🎤 虚拟麦克风", 24, COL_TEXT);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        TextView sub = label("说话声实时从扬声器 / 耳机播出，带降噪", 13, COL_DIM);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(4);
        sub.setLayoutParams(slp);
        root.addView(title);
        root.addView(sub);

        LinearLayout c1 = card();
        root.addView(c1);

        toggleBtn = new Button(this);
        toggleBtn.setText("开 始");
        toggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        toggleBtn.setTextColor(0xFFFFFFFF);
        toggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        toggleBtn.setBackground(round(COL_BLUE, 14));
        toggleBtn.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
        toggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle();
            }
        });
        c1.addView(toggleBtn);

        meter = new MeterView();
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(80));
        mlp.topMargin = dp(14);
        meter.setLayoutParams(mlp);
        c1.addView(meter);

        levelView = label("-60 dB", 12, COL_DIM);
        levelView.setGravity(Gravity.END);
        c1.addView(levelView);

        volLabel = label("音量 100%", 14, COL_DIM);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.topMargin = dp(10);
        volLabel.setLayoutParams(vlp);
        c1.addView(volLabel);

        volBar = new SeekBar(this);
        volBar.setMax(300);
        volBar.setProgress(100);
        volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                gainVol = p / 100f;
                volLabel.setText("音量 " + p + "%");
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        c1.addView(volBar);

        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        volRow.setLayoutParams(rlp);
        volRow.setGravity(Gravity.CENTER_VERTICAL);

        sysVolView = label("", 12, COL_DIM);
        sysVolView.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        volRow.addView(sysVolView);

        Button upBtn = new Button(this);
        upBtn.setText("调大媒体音量");
        upBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        upBtn.setTextColor(0xFFFFFFFF);
        upBtn.setBackground(round(0xFF243041, 10));
        upBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                raiseMediaVolume();
            }
        });
        volRow.addView(upBtn);

        Button beepBtn = new Button(this);
        beepBtn.setText("测试扬声器");
        beepBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        beepBtn.setTextColor(0xFFFFFFFF);
        beepBtn.setBackground(round(0xFF243041, 10));
        beepBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                beep();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = dp(8);
        beepBtn.setLayoutParams(blp);
        volRow.addView(beepBtn);

        c1.addView(volRow);
        refreshSysVolume();

        CheckBox denoiseBox = new CheckBox(this);
        denoiseBox.setText("降噪（抑制背景噪声）");
        denoiseBox.setTextColor(COL_TEXT);
        denoiseBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        denoiseBox.setChecked(true);
        denoiseBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                denoise = isChecked;
            }
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(6);
        denoiseBox.setLayoutParams(dlp);
        c1.addView(denoiseBox);

        CheckBox afcBox = new CheckBox(this);
        afcBox.setText("去啸叫（自适应陷波）");
        afcBox.setTextColor(COL_TEXT);
        afcBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        afcBox.setChecked(true);
        afcBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                afc = isChecked;
                if (afcView != null) {
                    afcView.setText(isChecked ? "啸叫抑制：待机" : "啸叫抑制：已关闭");
                }
            }
        });
        LinearLayout.LayoutParams alpp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        afcBox.setLayoutParams(alpp);
        c1.addView(afcBox);

        afcView = label("啸叫抑制：待机", 11, COL_DIM);
        c1.addView(afcView);

        statusView = label("", 12, COL_DIM);
        statusView.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.topMargin = dp(12);
        statusView.setLayoutParams(stlp);
        c1.addView(statusView);

        LinearLayout c2 = card();
        root.addView(c2);

        TextView soundTitle = label("🎛 音效板", 16, COL_TEXT);
        soundTitle.setTypeface(Typeface.DEFAULT_BOLD);
        c2.addView(soundTitle);

        LinearLayout sbtns = new LinearLayout(this);
        sbtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.topMargin = dp(10);
        sbtns.setLayoutParams(sblp);

        Button importBtn = new Button(this);
        importBtn.setText("＋ 导入音频");
        importBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        importBtn.setTextColor(0xFFFFFFFF);
        importBtn.setBackground(round(COL_BLUE, 12));
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSoundPicker();
            }
        });
        sbtns.addView(importBtn);

        Button stopBtn = new Button(this);
        stopBtn.setText("■ 全部停止");
        stopBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        stopBtn.setTextColor(0xFFFFFFFF);
        stopBtn.setBackground(round(0xFF243041, 12));
        LinearLayout.LayoutParams sblp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp2.leftMargin = dp(8);
        stopBtn.setLayoutParams(sblp2);
        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopAllSounds();
                setStatus("已停止全部音效");
            }
        });
        sbtns.addView(stopBtn);
        c2.addView(sbtns);

        soundsBox = new LinearLayout(this);
        soundsBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams sblp3 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp3.topMargin = dp(8);
        soundsBox.setLayoutParams(sblp3);
        c2.addView(soundsBox);

        TextView soundHint = label("支持 mp3 / wav / m4a / ogg 等，点播放可与麦克风同时出声", 11, COL_DIM);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(6);
        soundHint.setLayoutParams(hintLp);
        c2.addView(soundHint);

        refreshSounds();

        TextView tips = label("使用提示\n• 降噪默认开启（谱减 + 高通），关掉可听原声\n• 外放时音量别开太大，避免啸叫；戴耳机效果最好\n• 保持本页在前台，系统会限制后台应用收音\n• 声音输出到当前声音设备（不插耳机＝外放）",
                12, COL_DIM);
        tips.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(18);
        tips.setLayoutParams(tlp);
        root.addView(tips);
    }

    private void setStatus(String s) {
        statusView.setText(s);
    }

    private void postStatus(final String s) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                setStatus(s);
            }
        });
    }

    // ---------------- sound pad ----------------

    private void openSoundPicker() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("audio/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_PICK);
        } catch (Throwable e) {
            setStatus("打不开文件选择器：" + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null) {
            return;
        }
        List<Uri> uris = new ArrayList<Uri>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                uris.add(clip.getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        int ok = 0;
        for (Uri u : uris) {
            if (importSound(u)) {
                ok++;
            }
        }
        refreshSounds();
        setStatus(ok > 0 ? ("已导入 " + ok + " 个音频，点列表里的 ▶ 试听") : "没有导入任何音频");
    }

    private boolean importSound(Uri uri) {
        try {
            String name = queryDisplayName(uri);
            if (name == null || name.length() == 0) {
                name = "audio_" + System.currentTimeMillis();
            }
            File dst = new File(soundsDir, uniqueName(sanitize(name)));
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) {
                return false;
            }
            OutputStream out = new FileOutputStream(dst);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            try {
                in.close();
            } catch (Throwable ignored) {
            }
            try {
                out.close();
            } catch (Throwable ignored) {
            }
            return dst.length() > 0;
        } catch (Throwable e) {
            setStatus("导入失败：" + e.getMessage());
            return false;
        }
    }

    private String queryDisplayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    return c.getString(idx);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private String sanitize(String name) {
        String s = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (s.length() == 0) {
            s = "audio";
        }
        return s;
    }

    private String uniqueName(String base) {
        String name = base;
        int dot = base.lastIndexOf('.');
        String stem = dot > 0 ? base.substring(0, dot) : base;
        String ext = dot > 0 ? base.substring(dot) : "";
        int i = 1;
        while (new File(soundsDir, name).exists()) {
            name = stem + "_" + i + ext;
            i++;
        }
        return name;
    }

    private void refreshSounds() {
        if (soundsBox == null) {
            return;
        }
        soundsBox.removeAllViews();
        File[] files = soundsDir.listFiles();
        if (files == null || files.length == 0) {
            TextView empty = label("还没有音频，点「＋ 导入音频」添加", 12, COL_DIM);
            empty.setPadding(0, dp(6), 0, dp(2));
            soundsBox.addView(empty);
            return;
        }
        Arrays.sort(files);
        for (File f : files) {
            addSoundRow(f);
        }
    }

    private void addSoundRow(final File f) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        TextView name = label(f.getName(), 14, COL_TEXT);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(name);

        Button play = new Button(this);
        play.setText("▶");
        play.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        play.setTextColor(0xFFFFFFFF);
        play.setBackground(round(COL_GREEN, 10));
        play.setMinWidth(0);
        play.setMinimumWidth(0);
        play.setPadding(dp(14), 0, dp(14), 0);
        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playSound(f);
            }
        });
        row.addView(play);

        Button del = new Button(this);
        del.setText("✕");
        del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        del.setTextColor(0xFFB0B8C6);
        del.setBackground(round(0xFF1B2230, 10));
        del.setMinWidth(0);
        del.setMinimumWidth(0);
        del.setPadding(dp(12), 0, dp(12), 0);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.leftMargin = dp(6);
        del.setLayoutParams(dlp);
        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (f.delete()) {
                    refreshSounds();
                    setStatus("已删除 " + f.getName());
                }
            }
        });
        row.addView(del);

        soundsBox.addView(row);
    }

    private void playSound(File f) {
        try {
            MediaPlayer mp = new MediaPlayer();
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            mp.setAudioAttributes(attrs);
            mp.setDataSource(f.getAbsolutePath());
            mp.prepare();
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer m) {
                    releasePlayer(m);
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer m, int what, int extra) {
                    releasePlayer(m);
                    return true;
                }
            });
            mp.start();
            players.add(mp);
            setStatus("播放：" + f.getName());
        } catch (Throwable e) {
            setStatus("播放失败：" + e.getMessage());
        }
    }

    private void releasePlayer(MediaPlayer m) {
        try {
            m.stop();
        } catch (Throwable ignored) {
        }
        try {
            m.release();
        } catch (Throwable ignored) {
        }
        players.remove(m);
    }

    private void stopAllSounds() {
        for (MediaPlayer m : new ArrayList<MediaPlayer>(players)) {
            releasePlayer(m);
        }
    }

    // ---------------- media volume ----------------

    private void refreshSysVolume() {
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        String extra = cur == 0 ? "  ← 静音，会听不到声音！" : "";
        sysVolView.setText("媒体音量 " + cur + "/" + max + extra);
        sysVolView.setTextColor(cur == 0 ? COL_RED : COL_DIM);
    }

    private void raiseMediaVolume() {
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int target = Math.max(cur, (int) Math.ceil(max * 0.8));
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        refreshSysVolume();
    }

    // ---------------- test tone ----------------

    private void beep() {
        try {
            int sr = 44100;
            int dur = 350;
            final short[] buf = new short[sr * dur / 1000];
            double f = 880.0;
            int fade = (int) (sr * 0.02);
            for (int i = 0; i < buf.length; i++) {
                double env = Math.min(1.0, Math.min(i, buf.length - 1 - i) / (double) fade);
                buf[i] = (short) (Math.sin(2 * Math.PI * f * i / sr) * 12000 * env);
            }
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            AudioFormat fmt = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sr)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build();
            final AudioTrack t = new AudioTrack(attrs, fmt, buf.length * 2,
                    AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE);
            t.write(buf, 0, buf.length);
            t.play();
            ui.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        t.stop();
                        t.release();
                    } catch (Throwable ignored) {
                    }
                }
            }, dur + 150);
            setStatus("正在播放测试音（880 Hz）… 听得到就说明扬声器通路正常");
        } catch (Throwable e) {
            setStatus("测试音播放失败：" + e.getMessage());
        }
    }

    // ---------------- audio engine ----------------

    private void toggle() {
        if (running) {
            stopLoop();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        try {
            startLoop();
        } catch (Throwable e) {
            releaseAll();
            running = false;
            resetButton(false);
            setStatus("启动失败：" + e.getMessage());
        }
    }

    private void startLoop() {
        int[] rates = new int[]{48000, 44100, 22050};
        String err = null;
        for (int sr : rates) {
            try {
                attemptStart(sr);
                err = null;
                break;
            } catch (Throwable e) {
                releaseAll();
                err = e.getMessage();
            }
        }
        if (err != null) {
            throw new RuntimeException(err);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        resetButton(true);
        int latency = chunkFrames * 2000 / sampleRate + 20;
        setStatus("运行中 · " + (sampleRate / 1000f) + " kHz · 延迟约 " + latency
                + " ms · 输出到当前声音设备");
        ui.post(meterTick);
        audioThread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "voiceamp-audio");
        audioThread.start();
    }

    private void attemptStart(int sr) {
        int recMin = AudioRecord.getMinBufferSize(sr,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int trkMin = AudioTrack.getMinBufferSize(sr,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (recMin <= 0 || trkMin <= 0) {
            throw new IllegalStateException("设备不支持 " + sr + " Hz");
        }
        int frames = VoiceDsp.HOP;
        chunkFrames = frames;
        sampleRate = sr;
        dsp = new VoiceDsp(sr);

        record = new AudioRecord(MediaRecorder.AudioSource.MIC, sr,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(recMin, frames * 2 * 4));
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IllegalStateException("麦克风初始化失败");
        }
        disableEffects(record.getAudioSessionId());

        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        AudioFormat fmt = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sr)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build();
        int trkBuf = Math.max(trkMin, frames * 2 * 4);
        if (Build.VERSION.SDK_INT >= 26) {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(trkBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build();
        } else {
            track = new AudioTrack(attrs, fmt, trkBuf, AudioTrack.MODE_STREAM,
                    AudioManager.AUDIO_SESSION_ID_GENERATE);
        }
        record.startRecording();
        track.play();
        running = true;
    }

    private void loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        final short[] in = new short[VoiceDsp.HOP];
        final short[] out = new short[VoiceDsp.HOP];
        while (running) {
            int n = readFull(in, in.length);
            if (n != in.length) {
                if (n < 0 && running) {
                    postStatus("读取麦克风失败：" + n);
                }
                break;
            }
            if (dsp != null) {
                dsp.process(in, out, denoise, afc);
            }
            float g = gainVol;
            double sum = 0;
            for (int i = 0; i < out.length; i++) {
                float v = out[i] * g;
                if (v > 32767f) {
                    v = 32767f;
                } else if (v < -32768f) {
                    v = -32768f;
                }
                out[i] = (short) v;
                double s = out[i] / 32768.0;
                sum += s * s;
            }
            levelRms = (float) Math.sqrt(sum / out.length);
            int w = track.write(out, 0, out.length);
            if (w < 0 && running) {
                postStatus("音频输出失败：" + w);
                break;
            }
        }
    }

    private int readFull(short[] buf, int len) {
        int got = 0;
        while (got < len) {
            int n = record.read(buf, got, len - got);
            if (n < 0) {
                return n;
            }
            if (n == 0) {
                if (!running) {
                    return 0;
                }
                continue;
            }
            got += n;
        }
        return got;
    }

    /**
     * 实时降噪：90 Hz 高通 + 512 点 STFT（Hann 窗、50% 重叠）
     * 功率谱减法 + 帧级噪声跟踪（最小值统计）+ 增益时频平滑（抑制音乐噪声）。
     */
    private static final class VoiceDsp {
        static final int N = 512;
        static final int HOP = 256;

        private final double[] win = new double[N];
        private final double[] re = new double[N];
        private final double[] im = new double[N];
        private final double[] ola = new double[N];
        private final double[] tail = new double[N];
        private final double[] noiseP = new double[N / 2 + 1];
        private final double[] gainRaw = new double[N / 2 + 1];
        private final double[] gainSm = new double[N / 2 + 1];
        private final double[] pw = new double[N / 2 + 1];
        private final double[] score = new double[N / 2 + 1];
        private final boolean[] notched = new boolean[N / 2 + 1];
        private final double[] atten = new double[N / 2 + 1];
        private double guardGain = 1.0;
        volatile int howlCount;
        private double noiseRms = 1e-4;

        private final double b0, b1, b2, a1, a2;
        private double x1, x2, y1, y2;

        VoiceDsp(int sr) {
            for (int i = 0; i < N; i++) {
                win[i] = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / N);
            }
            for (int i = 0; i <= N / 2; i++) {
                gainSm[i] = 1.0;
                atten[i] = 1.0;
            }
            double w0 = 2.0 * Math.PI * 90.0 / sr;
            double cw = Math.cos(w0);
            double sw = Math.sin(w0);
            double alpha = sw / (2.0 * 0.707);
            double a0 = 1.0 + alpha;
            b0 = (1.0 + cw) / 2.0 / a0;
            b1 = -(1.0 + cw) / a0;
            b2 = b0;
            a1 = -2.0 * cw / a0;
            a2 = (1.0 - alpha) / a0;
        }

        void process(short[] in, short[] out, boolean denoise, boolean afc) {
            for (int i = 0; i < HOP; i++) {
                double x = in[i] / 32768.0;
                double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
                x2 = x1;
                x1 = x;
                y2 = y1;
                y1 = y;
                tail[i] = tail[i + HOP];
                tail[i + HOP] = y;
            }
            for (int i = 0; i < N; i++) {
                re[i] = tail[i] * win[i];
                im[i] = 0.0;
            }
            fft(re, im, false);

            double sum = 0.0;
            for (int i = 0; i < N; i++) {
                sum += tail[i] * tail[i];
            }
            double frameRms = Math.sqrt(sum / N);
            for (int k = 0; k <= N / 2; k++) {
                pw[k] = re[k] * re[k] + im[k] * im[k];
            }

            if (denoise) {
                boolean noiseFrame = frameRms < noiseRms * 1.8;
                for (int k = 0; k <= N / 2; k++) {
                    double p = pw[k];
                    if (noiseFrame) {
                        noiseP[k] = 0.95 * noiseP[k] + 0.05 * p;
                    } else {
                        noiseP[k] = Math.max(noiseP[k] * 0.9995, 1e-12);
                    }
                    double snr = p / (noiseP[k] + 1e-20);
                    double g = Math.sqrt(Math.max(0.0, 1.0 - 1.4 / Math.max(snr, 1e-9)));
                    if (g < 0.12) {
                        g = 0.12;
                    }
                    gainRaw[k] = g;
                }
                if (noiseFrame) {
                    noiseRms = 0.9 * noiseRms + 0.1 * frameRms;
                } else {
                    noiseRms = Math.min(noiseRms * 1.002 + 1e-7, 0.5);
                }
                for (int k = 1; k < N / 2; k++) {
                    double g = (gainRaw[k - 1] + 2.0 * gainRaw[k] + gainRaw[k + 1]) / 4.0;
                    gainSm[k] = 0.5 * gainSm[k] + 0.5 * g;
                }
                gainSm[0] = gainSm[1];
                gainSm[N / 2] = gainSm[N / 2 - 1];
            }

            if (afc) {
                updateAfc();
                for (int k = 0; k <= N / 2; k++) {
                    atten[k] = atten[k] * 0.85 + (notched[k] ? 0.05 : 1.0) * 0.15;
                }
            }

            for (int k = 0; k <= N / 2; k++) {
                double g = denoise ? gainSm[k] : 1.0;
                if (afc) {
                    g *= atten[k];
                }
                re[k] *= g;
                im[k] *= g;
                if (k > 0 && k < N / 2) {
                    re[N - k] *= g;
                    im[N - k] *= g;
                }
            }

            if (frameRms > 0.75) {
                guardGain = Math.max(0.15, guardGain * 0.9);
            } else {
                guardGain = Math.min(1.0, guardGain * 1.001 + 0.0005);
            }

            fft(re, im, true);
            for (int i = 0; i < N; i++) {
                ola[i] += re[i] * win[i] * (2.0 / 3.0);
            }
            for (int i = 0; i < HOP; i++) {
                double v = ola[i] * guardGain;
                if (v > 1.0) {
                    v = 1.0;
                } else if (v < -1.0) {
                    v = -1.0;
                }
                out[i] = (short) Math.round(v * 32767.0);
            }
            for (int i = 0; i < N - HOP; i++) {
                ola[i] = ola[i + HOP];
            }
            for (int i = N - HOP; i < N; i++) {
                ola[i] = 0.0;
            }
        }

        /**
         * 啸叫检测：找比邻域均值高 10 dB 以上的窄带峰，连续 4 帧以上才算啸叫，
         * 命中后给该 bin 加深度衰减（约 -26 dB），消失后缓慢恢复。
         */
        private void updateAfc() {
            int active = 0;
            for (int k = 3; k < N / 2 - 1; k++) {
                double local = 0.0;
                int cnt = 0;
                for (int d = 6; d <= 15; d++) {
                    int a = k - d;
                    int b = k + d;
                    if (a >= 0) {
                        local += pw[a];
                        cnt++;
                    }
                    if (b <= N / 2) {
                        local += pw[b];
                        cnt++;
                    }
                }
                if (cnt == 0) {
                    continue;
                }
                local /= cnt;
                boolean peak = pw[k] > local * 10.0 && pw[k] > 2e-7;
                if (peak) {
                    score[k] = Math.min(16.0, score[k] + 1.0);
                } else {
                    score[k] *= 0.90;
                }
                if (score[k] > 4.0) {
                    notched[k] = true;
                } else if (score[k] < 0.8) {
                    notched[k] = false;
                }
            }
            for (int k = 0; k <= N / 2; k++) {
                if (notched[k]) {
                    active++;
                }
            }
            if (active > 8) {
                for (int k = 0; k <= N / 2; k++) {
                    notched[k] = false;
                    score[k] = 0.0;
                }
                active = 0;
            }
            howlCount = active;
        }

        int howlCount() {
            return howlCount;
        }

        private static void fft(double[] re, double[] im, boolean inverse) {
            int n = re.length;
            for (int i = 1, j = 0; i < n; i++) {
                int bit = n >> 1;
                for (; (j & bit) != 0; bit >>= 1) {
                    j &= ~bit;
                }
                j |= bit;
                if (i < j) {
                    double tr = re[i];
                    re[i] = re[j];
                    re[j] = tr;
                    double ti = im[i];
                    im[i] = im[j];
                    im[j] = ti;
                }
            }
            for (int len = 2; len <= n; len <<= 1) {
                double ang = (inverse ? 2.0 : -2.0) * Math.PI / len;
                double wr = Math.cos(ang);
                double wi = Math.sin(ang);
                int half = len >> 1;
                for (int i = 0; i < n; i += len) {
                    double cr = 1.0;
                    double ci = 0.0;
                    for (int k = 0; k < half; k++) {
                        int a = i + k;
                        int b = a + half;
                        double tr = re[b] * cr - im[b] * ci;
                        double ti = re[b] * ci + im[b] * cr;
                        re[b] = re[a] - tr;
                        im[b] = im[a] - ti;
                        re[a] += tr;
                        im[a] += ti;
                        double ncr = cr * wr - ci * wi;
                        ci = cr * wi + ci * wr;
                        cr = ncr;
                    }
                }
            }
            if (inverse) {
                for (int i = 0; i < n; i++) {
                    re[i] /= n;
                    im[i] /= n;
                }
            }
        }
    }

    private final Runnable meterTick = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            meter.setLevel(levelRms);
            double db = 20 * Math.log10(Math.max(levelRms, 0.00001));
            if (db < -60) {
                db = -60;
            }
            levelView.setText(String.format(Locale.US, "%.0f dB", db));
            if (afcView != null) {
                if (!afc) {
                    afcView.setText("啸叫抑制：已关闭");
                } else if (dsp != null && dsp.howlCount() > 0) {
                    afcView.setText("啸叫抑制：已压制 " + dsp.howlCount() + " 处");
                } else {
                    afcView.setText("啸叫抑制：待机");
                }
            }
            ui.postDelayed(this, 60);
        }
    };

    private void stopLoop() {
        running = false;
        AudioRecord r = record;
        AudioTrack t = track;
        if (r != null) {
            try {
                r.stop();
            } catch (Throwable ignored) {
            }
        }
        if (audioThread != null) {
            try {
                audioThread.join(500);
            } catch (InterruptedException ignored) {
            }
            audioThread = null;
        }
        releaseAll();
        ui.removeCallbacks(meterTick);
        levelRms = 0;
        meter.setLevel(0);
        levelView.setText("-60 dB");
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        resetButton(false);
        setStatus("已停止");
    }

    private void releaseAll() {
        if (aec != null) {
            try {
                aec.release();
            } catch (Throwable ignored) {
            }
            aec = null;
        }
        if (ns != null) {
            try {
                ns.release();
            } catch (Throwable ignored) {
            }
            ns = null;
        }
        if (agc != null) {
            try {
                agc.release();
            } catch (Throwable ignored) {
            }
            agc = null;
        }
        if (track != null) {
            try {
                track.stop();
            } catch (Throwable ignored) {
            }
            try {
                track.release();
            } catch (Throwable ignored) {
            }
            track = null;
        }
        if (record != null) {
            try {
                record.release();
            } catch (Throwable ignored) {
            }
            record = null;
        }
    }

    private void disableEffects(int session) {
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(session);
                if (aec != null) {
                    aec.setEnabled(false);
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(session);
                if (ns != null) {
                    ns.setEnabled(false);
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            if (AutomaticGainControl.isAvailable()) {
                agc = AutomaticGainControl.create(session);
                if (agc != null) {
                    agc.setEnabled(false);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void resetButton(boolean isRunning) {
        if (toggleBtn == null) {
            return;
        }
        if (isRunning) {
            toggleBtn.setText("停 止");
            toggleBtn.setBackground(round(COL_RED, 14));
        } else {
            toggleBtn.setText("开 始");
            toggleBtn.setBackground(round(COL_BLUE, 14));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSysVolume();
        if (running) {
            setStatus("运行中 · " + (sampleRate / 1000f) + " kHz · 输出到当前声音设备");
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (running) {
            setStatus("已切到后台：系统会限制麦克风收音，请保持本页在前台");
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopAllSounds();
        if (running) {
            stopLoop();
        } else {
            releaseAll();
        }
    }

    // ---------------- meter view ----------------

    private class MeterView extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float level;

        MeterView() {
            super(MainActivity.this);
            bg.setColor(0xFF0B0E13);
            line.setColor(0xFF1C232F);
            line.setStrokeWidth(dp(1));
        }

        void setLevel(float v) {
            if (v < 0) {
                v = 0;
            }
            if (v > 1) {
                v = 1;
            }
            level = v;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth();
            int h = getHeight();
            r.set(0, 0, w, h);
            c.drawRoundRect(r, dp(10), dp(10), bg);
            float pad = dp(6);
            float maxW = w - pad * 2;
            float x = pad;
            while (x < w - pad) {
                c.drawLine(x, pad, x, h - pad, line);
                x += dp(32);
            }
            float lv = level * 1.6f;
            if (lv > 1) {
                lv = 1;
            }
            int color = lv > 0.9f ? COL_RED : (lv > 0.6f ? COL_AMBER : COL_GREEN);
            bar.setColor(color);
            r.set(pad, pad, pad + maxW * lv, h - pad);
            c.drawRoundRect(r, dp(6), dp(6), bar);
        }
    }
}
