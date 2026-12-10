package id.beluk.morse;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

public class MainActivity extends Activity {

    // ---- Morse table ----
    private static final String[] MORSE = {
            ".-", "-...", "-.-.", "-..", ".", "..-.", "--.", "....", "..", ".---",
            "-.-", ".-..", "--", "-.", "---", ".--.", "--.-", ".-.", "...", "-",
            "..-", "...-", ".--", "-..-", "-.--", "--..",
            "-----", ".----", "..---", "...--", "....-", ".....",
            "-....", "--...", "---..", "----."
    };

    private static final Map<String, Character> MORSE_MAP = new HashMap<>();
    static {
        String letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        for (int i = 0; i < letters.length(); i++) MORSE_MAP.put(MORSE[i], letters.charAt(i));
        String digits = "0123456789";
        for (int i = 0; i < digits.length(); i++) MORSE_MAP.put(MORSE[i + 26], digits.charAt(i));
        MORSE_MAP.put(".-.-.-", '.');
        MORSE_MAP.put("--...", ',');
        MORSE_MAP.put(".-.-.-", '.');
        MORSE_MAP.put("-..-", '?');
        MORSE_MAP.put("....", ' ');
    }

    // ---- UI ----
    private EditText inputText;
    private SeekBar speedBar;
    private TextView speedLabel, morseOut, decodeOut;
    private Button btnSend, btnStop, btnKey, btnListen, btnClear;

    // ---- Audio ----
    private AudioTrack audioTrack;
    private Thread playThread;
    private volatile boolean playing;
    private volatile boolean keyHeld;

    private AudioRecord audioRecord;
    private Thread listenThread;
    private volatile boolean listening;
    private volatile boolean micOn;

    // ---- Decode state ----
    private long lastToneEnd = 0;
    private long lastSilenceStart = 0;
    private boolean wasOn = false;
    private StringBuilder currentSymbol = new StringBuilder();
    private StringBuilder decoded = new StringBuilder();

    // ---- Beep engine ----
    private static final int SAMPLE_RATE = 8000;
    private static final double TONE_HZ = 700.0;

    private void beep(double durationMs) {
        if (!playing && !keyHeld) return;
        int samples = (int) (SAMPLE_RATE * durationMs / 1000.0);
        short[] buffer = new short[samples];
        for (int i = 0; i < samples; i++) {
            double t = (double) i / SAMPLE_RATE;
            double v = Math.sin(2.0 * Math.PI * TONE_HZ * t);
            // fade in/out to avoid clicks
            double fade = 1.0;
            if (i < 50) fade = (double) i / 50.0;
            else if (i > samples - 50) fade = (double) (samples - i) / 50.0;
            buffer[i] = (short) (v * 12000 * fade);
        }
        writeTrack(buffer);
    }

    private void writeTrack(short[] buffer) {
        try {
            if (audioTrack == null) {
                int minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                audioTrack = new AudioTrack(AudioManager.STREAM_MUSIC, SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, buffer.length * 2), 0);
            }
            audioTrack.write(buffer, 0, buffer.length);
        } catch (Exception ignored) {
        }
    }

    private void closeTrack() {
        if (audioTrack != null) {
            try { audioTrack.stop(); audioTrack.release(); } catch (Exception ignored) { }
            audioTrack = null;
        }
    }

    // ---- Text -> Morse -> Sound ----
    private String textToMorse(String text) {
        StringBuilder sb = new StringBuilder();
        for (char c : text.toUpperCase().toCharArray()) {
            if (c == ' ') { sb.append(" "); continue; }
            String code = MORSE_CODE.get(c);
            if (code != null) sb.append(code).append(" ");
        }
        return sb.toString().trim();
    }

    private static final Map<Character, String> MORSE_CODE = new HashMap<>();
    static {
        String letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        for (int i = 0; i < letters.length(); i++) MORSE_CODE.put(letters.charAt(i), MORSE[i]);
        String digits = "0123456789";
        for (int i = 0; i < digits.length(); i++) MORSE_CODE.put(digits.charAt(i), MORSE[i + 26]);
        MORSE_CODE.put('.', ".-.-.-");
        MORSE_CODE.put(',', "--...");
        MORSE_CODE.put('?', "-..-");
        MORSE_CODE.put('-', "-....-");
    }

    private void playMorse(final String morse) {
        stopPlaying();
        playing = true;
        btnSend.setEnabled(false);
        btnStop.setEnabled(true);
        final int wpm = speedBar.getProgress();
        final long unit = 1200 / wpm; // 1 unit in ms

        playThread = new Thread(() -> {
            if (audioTrack == null) {
                int minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                audioTrack = new AudioTrack(AudioManager.STREAM_MUSIC, SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, 8192), 0);
            }
            audioTrack.play();
            try {
                String[] symbols = morse.split(" ");
                for (String sym : symbols) {
                    if (!playing) break;
                    if (sym.isEmpty()) continue;
                    for (char ch : sym.toCharArray()) {
                        if (!playing) break;
                        if (ch == '.') { beep(unit); sleep(unit); }
                        else if (ch == '-') { beep(unit * 3); sleep(unit); }
                    }
                    sleep(unit * 3); // gap between symbols
                }
            } finally {
                closeTrack();
                runOnUiThread(() -> {
                    playing = false;
                    btnSend.setEnabled(true);
                    btnStop.setEnabled(false);
                });
            }
        });
        playThread.start();
    }

    private void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    private void stopPlaying() {
        playing = false;
        keyHeld = false;
        if (playThread != null) playThread.interrupt();
        closeTrack();
        btnSend.setEnabled(true);
        btnStop.setEnabled(false);
    }

    // ---- Manual key ----
    private void keyDown() {
        keyHeld = true;
        if (playing) return;
        int wpm = speedBar.getProgress();
        long unit = 1200 / wpm;
        beep(unit);
    }

    private void keyUp(long heldMs) {
        keyHeld = false;
        if (playing) return;
        int wpm = speedBar.getProgress();
        long unit = 1200 / wpm;
        if (heldMs > unit * 1.5) {
            beep(unit * 3);
            morseOut.append("-");
        } else {
            morseOut.append(".");
        }
        morseOut.append(" ");
    }

    // ---- Mic decoding ----
    private void startListening() {
        if (!hasAudioPermission()) return;
        stopListening();
        decoded.setLength(0);
        decodeOut.setText("");
        currentSymbol.setLength(0);
        wasOn = false;
        listening = true;
        btnListen.setText("Stop dekoding");

        final int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        audioRecord = new AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, 8192));
        audioRecord.startRecording();

        final short[] buffer = new short[1024];
        listenThread = new Thread(() -> {
            int wpm = speedBar.getProgress();
            long unit = 1200 / wpm;
            long silenceLimit = (long) (unit * 1.5); // silence longer than this ends a symbol
            long wordLimit = unit * 3;      // silence longer than this ends a word

            while (listening) {
                int read = audioRecord.read(buffer, 0, buffer.length);
                if (read <= 0) continue;

                // RMS level
                double sum = 0;
                for (int i = 0; i < read; i++) sum += (double) buffer[i] * buffer[i];
                double rms = Math.sqrt(sum / read);
                boolean tone = rms > 350.0; // amplitude threshold

                long now = System.currentTimeMillis();
                if (tone && !wasOn) {
                    // tone just started
                    lastSilenceStart = now;
                    wasOn = true;
                } else if (!tone && wasOn) {
                    // tone just ended
                    wasOn = false;
                    long toneLen = now - lastSilenceStart;
                    if (toneLen > unit * 1.5) currentSymbol.append("-");
                    else if (toneLen > 0) currentSymbol.append(".");

                    long silence = now - lastToneEnd;
                    if (silence > wordLimit) {
                        decodeChar(' ');
                    } else if (silence > silenceLimit) {
                        decodeSymbol();
                    }
                    lastToneEnd = now;
                } else if (!tone) {
                    // keep checking silence for char/word boundaries
                    if (wasOn == false) {
                        long silence = now - lastToneEnd;
                        if (silence > wordLimit && lastToneEnd > 0) {
                            decodeChar(' ');
                            lastToneEnd = now;
                        } else if (silence > silenceLimit && lastToneEnd > 0) {
                            decodeSymbol();
                            lastToneEnd = now;
                        }
                    }
                }
            }
            try { audioRecord.stop(); audioRecord.release(); } catch (Exception ignored) { }
        });
        listenThread.start();
    }

    private void decodeSymbol() {
        if (currentSymbol.length() == 0) return;
        String sym = currentSymbol.toString();
        Character c = MORSE_MAP.get(sym);
        currentSymbol.setLength(0);
        decodeChar(c != null ? c : '?');
    }

    private void decodeChar(char c) {
        decoded.append(c);
        decodeOut.setText(decoded.toString());
    }

    private void stopListening() {
        listening = false;
        btnListen.setText("Mulai dekoding");
        if (listenThread != null) listenThread.interrupt();
        if (audioRecord != null) {
            try { audioRecord.stop(); audioRecord.release(); } catch (Exception ignored) { }
            audioRecord = null;
        }
    }

    private boolean hasAudioPermission() {
        return Build.VERSION.SDK_INT < 23 ||
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    // ---- Activity ----
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        inputText = findViewById(R.id.inputText);
        speedBar = findViewById(R.id.speedBar);
        speedLabel = findViewById(R.id.speedLabel);
        morseOut = findViewById(R.id.morseOut);
        decodeOut = findViewById(R.id.decodeOut);
        btnSend = findViewById(R.id.btnSend);
        btnStop = findViewById(R.id.btnStop);
        btnKey = findViewById(R.id.btnKey);
        btnListen = findViewById(R.id.btnListen);
        btnClear = findViewById(R.id.btnClear);

        speedBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                speedLabel.setText(progress + " WPM");
            }
            @Override
            public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        btnSend.setOnClickListener(v -> {
            String text = inputText.getText().toString().trim();
            if (text.isEmpty()) return;
            String morse = textToMorse(text);
            morseOut.setText(morse);
            playMorse(morse);
        });

        btnStop.setOnClickListener(v -> stopPlaying());

        btnKey.setOnTouchListener(new View.OnTouchListener() {
            private long downTime;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downTime = System.currentTimeMillis();
                        keyDown();
                        return true;
                    case MotionEvent.ACTION_UP:
                        keyUp(System.currentTimeMillis() - downTime);
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        keyHeld = false;
                        return true;
                }
                return false;
            }
        });

        btnListen.setOnClickListener(v -> {
            if (listening) stopListening();
            else startListening();
        });

        btnClear.setOnClickListener(v -> {
            stopListening();
            stopPlaying();
            morseOut.setText("");
            decodeOut.setText("");
            decoded.setLength(0);
            currentSymbol.setLength(0);
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopPlaying();
        stopListening();
    }
}
