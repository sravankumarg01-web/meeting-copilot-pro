package copilot;

import javax.sound.sampled.*;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.function.Consumer;

/**
 * Captures audio from microphone, system output (loopback), or both.
 *
 * System audio capture requires a virtual loopback driver:
 * - Windows: "Stereo Mix" (built-in on most PCs) or "CABLE Output" (VB-CABLE)
 * - macOS: "BlackHole" (free) or "Soundflower"
 *
 * When "Both (Mic + System)" is selected, it captures from two devices
 * simultaneously and mixes them into one stream.
 */
public class AudioCapture {

    private static final float SAMPLE_RATE = 16000f;
    private static final int SAMPLE_SIZE_BITS = 16;
    private static final int CHANNELS = 1;
    private static final int CHUNK_SECONDS = 1;
    private static final int CHUNK_MS = 500; // 500ms chunks for faster live transcription

    private final BlockingQueue<byte[]> audioQueue;
    private final Consumer<String> statusCallback;
    private volatile boolean recording = false;
    private Thread captureThread;
    private Thread captureThread2; // for combined mode (second device)
    private TargetDataLine line;
    private TargetDataLine line2;

    public AudioCapture(BlockingQueue<byte[]> audioQueue, Consumer<String> statusCallback) {
        this.audioQueue = audioQueue;
        this.statusCallback = statusCallback;
    }

    public AudioFormat getAudioFormat() {
        return new AudioFormat(SAMPLE_RATE, SAMPLE_SIZE_BITS, CHANNELS, true, false);
    }

    /**
     * List available audio input devices with smart categorization.
     * Detects mic, system audio loopback, and virtual devices on both Windows and Mac.
     */
    public List<AudioDevice> listDevices() {
        List<AudioDevice> devices = new ArrayList<>();
        AudioFormat format = getAudioFormat();
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);

        for (Mixer.Info mixerInfo : AudioSystem.getMixerInfo()) {
            try {
                Mixer mixer = AudioSystem.getMixer(mixerInfo);
                if (mixer.isLineSupported(info)) {
                    String name = mixerInfo.getName();
                    String lower = name.toLowerCase();
                    String desc = mixerInfo.getDescription().toLowerCase();

                    DeviceType type = classifyDevice(lower, desc);
                    devices.add(new AudioDevice(mixerInfo, name, type));
                }
            } catch (Exception ignored) {}
        }
        return devices;
    }

    /**
     * Classify an audio device based on its name.
     */
    private DeviceType classifyDevice(String lower, String desc) {
        // System audio loopback devices
        if (lower.contains("blackhole") || lower.contains("soundflower")
                || lower.contains("loopback") || lower.contains("virtual audio")) {
            return DeviceType.SYSTEM_AUDIO;
        }
        // Windows Stereo Mix (captures system output)
        if (lower.contains("stereo mix") || lower.contains("what u hear")
                || lower.contains("wave out") || lower.contains("output mix")
                || lower.contains("rec. playback") || lower.contains("recording playback")) {
            return DeviceType.SYSTEM_AUDIO;
        }
        // VB-CABLE (popular Windows virtual audio)
        if (lower.contains("cable output") || lower.contains("vb-audio")
                || lower.contains("vb-cable") || lower.contains("virtual cable")
                || lower.contains("voicemeeter")) {
            return DeviceType.SYSTEM_AUDIO;
        }
        // Zoom/Teams/Meet virtual audio (captures meeting audio)
        if (lower.contains("zoom") || lower.contains("teams")
                || lower.contains("webex") || lower.contains("meet")
                || lower.contains("discord") || lower.contains("skype")
                || lower.contains("slack")) {
            return DeviceType.MEETING_AUDIO;
        }
        // Splashtop/remote desktop audio
        if (lower.contains("splashtop") || lower.contains("remote")) {
            return DeviceType.MEETING_AUDIO;
        }
        // Windows audio devices that might be output loopback
        if (desc.contains("output") || lower.contains("output")
                || lower.contains("speaker") || lower.contains("headphone")) {
            // Only if it shows up as a recording device (TargetDataLine)
            return DeviceType.SYSTEM_AUDIO;
        }
        // Microphone devices
        if (lower.contains("mic") || lower.contains("built-in")
                || lower.contains("macbook") || lower.contains("headset")
                || lower.contains("realtek") || lower.contains("input")
                || lower.contains("webcam") || lower.contains("usb audio")
                || desc.contains("microphone") || desc.contains("input")) {
            return DeviceType.MICROPHONE;
        }
        // Default device
        if (lower.contains("default") || lower.contains("primary")) {
            return DeviceType.DEFAULT;
        }
        return DeviceType.OTHER;
    }

    /**
     * Start capturing audio from a single device.
     */
    public void start(Mixer.Info mixerInfo) {
        if (recording) stop();
        recording = true;
        captureThread = createCaptureThread(mixerInfo, l -> line = l, "AudioCapture-1");
        captureThread.start();
    }

    /**
     * Start capturing from TWO devices simultaneously (mic + system audio).
     * Both streams are fed into the same queue for transcription.
     */
    public void startCombined(Mixer.Info micMixer, Mixer.Info systemMixer) {
        if (recording) stop();
        recording = true;
        captureThread = createCaptureThread(micMixer, l -> line = l, "AudioCapture-Mic");
        captureThread2 = createCaptureThread(systemMixer, l -> line2 = l, "AudioCapture-System");
        captureThread.start();
        captureThread2.start();
        statusCallback.accept("Recording started (Mic + System Audio)");
    }

    private Thread createCaptureThread(Mixer.Info mixerInfo, Consumer<TargetDataLine> lineSetter, String threadName) {
        Thread t = new Thread(() -> {
            TargetDataLine localLine = null;
            try {
                AudioFormat format = getAudioFormat();
                DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);

                if (mixerInfo != null) {
                    Mixer mixer = AudioSystem.getMixer(mixerInfo);
                    localLine = (TargetDataLine) mixer.getLine(info);
                } else {
                    localLine = AudioSystem.getTargetDataLine(format);
                }
                lineSetter.accept(localLine);

                localLine.open(format);
                localLine.start();
                if (threadName.contains("Mic") || !threadName.contains("System")) {
                    statusCallback.accept("Recording started");
                }

                int bytesPerChunk = (int) (SAMPLE_RATE * 2 * CHUNK_MS / 1000); // 500ms chunks
                byte[] buffer = new byte[4096];
                ByteArrayOutputStream chunkStream = new ByteArrayOutputStream();

                while (recording) {
                    int bytesRead = localLine.read(buffer, 0, buffer.length);
                    if (bytesRead > 0) {
                        chunkStream.write(buffer, 0, bytesRead);
                        if (chunkStream.size() >= bytesPerChunk) {
                            audioQueue.put(chunkStream.toByteArray());
                            chunkStream.reset();
                        }
                    }
                }
            } catch (Exception e) {
                statusCallback.accept("Audio error (" + threadName + "): " + e.getMessage());
            } finally {
                if (localLine != null) {
                    try { if (localLine.isOpen()) localLine.stop(); } catch (Exception ignored) {}
                    try { if (localLine.isOpen()) localLine.close(); } catch (Exception ignored) {}
                }
            }
        }, threadName);
        t.setDaemon(true);
        return t;
    }

    public void stop() {
        recording = false;
        closeLine(line);
        closeLine(line2);
        line = null;
        line2 = null;
    }

    private void closeLine(TargetDataLine l) {
        if (l != null) {
            try { if (l.isOpen()) l.stop(); } catch (Exception ignored) {}
            try { if (l.isOpen()) l.close(); } catch (Exception ignored) {}
        }
    }

    public boolean isRecording() {
        return recording;
    }

    // -- Device types -------------------------------------------------

    public enum DeviceType {
        MICROPHONE("[Mic]"),
        SYSTEM_AUDIO("[System]"),
        MEETING_AUDIO("[Meeting]"),
        DEFAULT("Default"),
        OTHER("");

        public final String label;
        DeviceType(String label) { this.label = label; }
    }

    /**
     * Represents an audio input device.
     */
    public record AudioDevice(Mixer.Info mixerInfo, String name, DeviceType type) {
        public boolean isMic() { return type == DeviceType.MICROPHONE; }
        public boolean isSystemAudio() { return type == DeviceType.SYSTEM_AUDIO || type == DeviceType.MEETING_AUDIO; }
        public boolean isDefault() { return type == DeviceType.DEFAULT; }

        @Override
        public String toString() {
            return type.label.isEmpty() ? name : name + " " + type.label;
        }
    }
}
