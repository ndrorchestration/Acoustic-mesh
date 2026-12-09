package org.ndr.asis.scanner;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.*;
import android.media.*;
import android.os.*;
import android.view.WindowManager;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.nio.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

public final class MainActivity extends Activity implements SensorEventListener {
    private static final int RATE = 48000, LIMIT_MS = 15000;
    private static final int[] TYPES = {Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE,
        Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_PRESSURE,
        Sensor.TYPE_LIGHT, Sensor.TYPE_PROXIMITY};
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SensorManager sensors;
    private TextView status;
    private Button start, stop, mark, export;
    private volatile boolean running;
    private boolean busy;
    private BufferedWriter sensorLog, markerLog;
    private File dir, bundle;
    private JSONObject metadata;
    private String sensorError = "";
    private long sessionStart;
    private final Runnable timeout = () -> requestStop("duration_limit");
    private String stopReason = "";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sensors = getSystemService(SensorManager.class);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(32, 48, 32, 32);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        setContentView(scroll);
        TextView heading = new TextView(this);
        heading.setTextSize(24);
        heading.setText("ASIS Spatial Scanner — experimental capture");
        panel.addView(heading);
        status = new TextView(this);
        status.setText("Records microphone and motion sensors for up to 15 seconds. Stay in the app. Obtain consent from everyone nearby. No network upload, camera or location. Export only when you choose. No room map is generated yet.");
        panel.addView(status);
        start = button(panel, "Consent and start capture", () -> {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            else begin();
        });
        stop = button(panel, "Stop capture", () -> requestStop("user_stop"));
        mark = button(panel, "Mark observation", () -> {
            if (!running) return;
            try { markerLog.write(Long.toString(SystemClock.elapsedRealtimeNanos()) + "\n"); }
            catch (IOException e) { sensorError = e.toString(); requestStop("marker_io_error"); }
        });
        export = button(panel, "Export evidence ZIP", () -> {
            if (bundle == null || busy) return;
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/zip");
            intent.putExtra(Intent.EXTRA_TITLE, bundle.getName());
            startActivityForResult(intent, 2);
        });
        controls();
    }
    private Button button(LinearLayout panel, String title, Runnable action) {
        Button b = new Button(this); b.setText(title); panel.addView(b);
        b.setOnClickListener(v -> action.run()); return b;
    }
    private void controls() {
        start.setEnabled(!busy); stop.setEnabled(running); mark.setEnabled(running);
        export.setEnabled(!busy && bundle != null);
    }
    @Override public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r,p,g);
        if (r == 1 && g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED)
            status.setText("Permission granted. Tap Consent and start capture to begin.");
    }
    private void begin() {
        if (busy) return;
        busy = true; sensorError = ""; stopReason = ""; controls();
        try {
            dir = new File(getCacheDir(), "asis-" + UUID.randomUUID());
            if (!dir.mkdir()) throw new IOException("Cannot create session directory");
            metadata = new JSONObject();
            metadata.put("schema", "asis-capture-v0.1");
            metadata.put("session_id", dir.getName());
            metadata.put("source_revision", BuildConfig.SOURCE_REVISION);
            metadata.put("device_model", Build.MODEL);
            metadata.put("manufacturer", Build.MANUFACTURER);
            metadata.put("android_build", Build.DISPLAY);
            metadata.put("sdk", Build.VERSION.SDK_INT);
            metadata.put("timebase", "BOOTTIME nanoseconds, decimal strings");
            metadata.put("consent", "explicit_local_capture");
            metadata.put("calibration", "UNESTABLISHED");
            metadata.put("configuration", new JSONObject().put("requested_rate_hz", RATE)
                .put("audio_format", "signed PCM16 little endian mono")
                .put("sensor_requested_period_us", 20000).put("duration_limit_ms", LIMIT_MS));
            sensorLog = writer("sensors.jsonl");
            markerLog = writer("markers.txt");
            JSONArray inventory = new JSONArray();
            for (Sensor s : sensors.getSensorList(Sensor.TYPE_ALL)) {
                inventory.put(new JSONObject().put("id",s.getId()).put("name",s.getName())
                    .put("type",s.getType()).put("vendor",s.getVendor()).put("version",s.getVersion())
                    .put("min_delay_us",s.getMinDelay()).put("max_delay_us",s.getMaxDelay())
                    .put("reporting_mode",s.getReportingMode()).put("resolution",s.getResolution())
                    .put("max_range",s.getMaximumRange()).put("hardware_backing","UNKNOWN"));
            }
            metadata.put("inventory", inventory);
            JSONArray streams = new JSONArray();
            sessionStart = SystemClock.elapsedRealtimeNanos();
            metadata.put("start_ns", Long.toString(sessionStart));
            metadata.put("start_utc_ms", System.currentTimeMillis());
            running = true;
            for (int type : TYPES) {
                Sensor s = sensors.getDefaultSensor(type);
                boolean registered = s != null && sensors.registerListener(this,s,20000,ui);
                streams.put(new JSONObject().put("type",type).put("available",s!=null)
                    .put("registered",registered).put("id",s == null ? JSONObject.NULL : s.getId()));
            }
            metadata.put("streams",streams);
            status.setText("Recording — hold or move slowly. Mark positions if useful. Stop at any time.");
            controls();
            ui.postDelayed(timeout,LIMIT_MS);
            new Thread(this::recordAudio,"asis-audio").start();
        } catch (Exception e) {
            running = false; busy = false; sensors.unregisterListener(this);
            closeQuietly(sensorLog); closeQuietly(markerLog);
            status.setText("Capture could not start: " + e); controls();
        }
    }
    private BufferedWriter writer(String name) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(new FileOutputStream(new File(dir,name)), java.nio.charset.StandardCharsets.UTF_8));
    }
    private void requestStop(String reason) {
        if (!running) return;
        stopReason = reason; running = false;
        ui.removeCallbacks(timeout); sensors.unregisterListener(this);
        status.setText("Finalizing capture…"); controls();
    }
    @Override public void onSensorChanged(SensorEvent e) {
        if (!running) return;
        try {
            JSONArray values = new JSONArray();
            for (float value : e.values) values.put(Float.isFinite(value) ? (Object)value : JSONObject.NULL);
            sensorLog.write(new JSONObject().put("t_ns",Long.toString(e.timestamp))
                .put("sensor_id",e.sensor.getId()).put("type",e.sensor.getType())
                .put("accuracy",e.accuracy).put("values",values).toString());
            sensorLog.newLine();
        } catch (Exception ex) { sensorError = ex.toString(); requestStop("sensor_io_error"); }
    }
    @Override public void onAccuracyChanged(Sensor s,int accuracy) {}
    private void recordAudio() {
        AudioRecord audio = null;
        long frames = 0, anchors = 0, unavailable = 0;
        String error = "";
        JSONObject result = new JSONObject();
        try (OutputStream pcm = new BufferedOutputStream(new FileOutputStream(new File(dir,"audio.pcm")));
             BufferedWriter timing = writer("audio-timestamps.jsonl")) {
            AudioManager manager = getSystemService(AudioManager.class);
            boolean unprocessed = "true".equalsIgnoreCase(manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
            int source = unprocessed ? MediaRecorder.AudioSource.UNPROCESSED : MediaRecorder.AudioSource.MIC;
            int min = AudioRecord.getMinBufferSize(RATE,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) throw new IOException("Unsupported audio configuration");
            audio = new AudioRecord.Builder().setAudioSource(source)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(min,8192)).build();
            if (audio.getState()!=AudioRecord.STATE_INITIALIZED) throw new IOException("Audio initialization failed");
            result.put("requested_source",source).put("unprocessed_advertised",unprocessed)
                .put("actual_rate_hz",audio.getSampleRate()).put("channel_count",audio.getChannelCount());
            if (running) audio.startRecording();
            short[] block = new short[960];
            ByteBuffer bytes = ByteBuffer.allocate(block.length*2).order(ByteOrder.LITTLE_ENDIAN);
            AudioTimestamp stamp = new AudioTimestamp();
            while (running && frames < (long)RATE * 16) {
                int n = audio.read(block,0,block.length,AudioRecord.READ_BLOCKING);
                if (n <= 0) throw new IOException("Audio read returned " + n);
                bytes.clear(); for (int i=0;i<n;i++) bytes.putShort(block[i]);
                pcm.write(bytes.array(),0,n*2); frames += n;
                int code = audio.getTimestamp(stamp,AudioTimestamp.TIMEBASE_BOOTTIME);
                JSONObject row = new JSONObject().put("frames_written",Long.toString(frames))
                    .put("poll_ns",Long.toString(SystemClock.elapsedRealtimeNanos())).put("status",code);
                if (code == AudioRecord.SUCCESS) {
                    row.put("frame_position",Long.toString(stamp.framePosition))
                        .put("timestamp_ns",Long.toString(stamp.nanoTime)); anchors++;
                } else unavailable++;
                timing.write(row.toString()); timing.newLine();
            }
        } catch (Exception e) { error = e.toString(); }
        finally {
            if (audio != null) {
                try { if (audio.getRecordingState()==AudioRecord.RECORDSTATE_RECORDING) audio.stop(); }
                catch (RuntimeException ignored) {}
                audio.release();
            }
        }
        try { result.put("frames_written",frames).put("successful_timestamp_polls",anchors)
            .put("failed_timestamp_polls",unavailable).put("error",error); }
        catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        final String failure = error;
        ui.post(() -> finishCapture(result, failure));
    }
    private void finishCapture(JSONObject audio, String failure) {
        requestStop(failure.isEmpty() ? "audio_frame_limit" : "audio_error");
        try {
            if (sensorLog != null) sensorLog.close();
            if (markerLog != null) markerLog.close();
            metadata.put("end_ns",Long.toString(SystemClock.elapsedRealtimeNanos()))
                .put("stop_reason",stopReason).put("audio",audio).put("sensor_error",sensorError)
                .put("capture_status",failure.isEmpty() && sensorError.isEmpty() &&
                    audio.optLong("frames_written")>0 ? "CAPTURED_UNVALIDATED" : "INCOMPLETE")
                .put("synchronization_status","UNVALIDATED");
        } catch (Exception e) {
            busy = false; status.setText("Finalization failed: "+e); controls(); return;
        }
        new Thread(() -> {
            try {
                String[] names = {"audio.pcm","audio-timestamps.jsonl","sensors.jsonl","markers.txt"};
                JSONObject hashes = new JSONObject();
                for (String name : names) hashes.put(name,sha256(new File(dir,name)));
                metadata.put("sha256",hashes);
                try (BufferedWriter w = writer("manifest.json")) { w.write(metadata.toString(2)); }
                File output = new File(dir,dir.getName()+".zip");
                try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(output))) {
                    for (String name : new String[]{"manifest.json",names[0],names[1],names[2],names[3]}) {
                        zip.putNextEntry(new ZipEntry(name));
                        try (InputStream in = new FileInputStream(new File(dir,name))) { copy(in,zip); }
                        zip.closeEntry();
                    }
                }
                ui.post(() -> { bundle=output; busy=false;
                    status.setText("Capture saved locally: "+metadata.optString("capture_status")+
                        ". Review and export if desired. No physical validation or geometry claim."); controls(); });
            } catch (Exception e) { ui.post(() -> { busy=false; status.setText("Export preparation failed: "+e); controls(); }); }
        },"asis-bundle").start();
    }
    private static void copy(InputStream in,OutputStream out) throws IOException {
        byte[] buffer = new byte[8192]; int n; while ((n=in.read(buffer))!=-1) out.write(buffer,0,n);
    }
    private static String sha256(File f) throws Exception {
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        try (InputStream in=new FileInputStream(f)) { byte[] b=new byte[8192]; int n; while ((n=in.read(b))!=-1) d.update(b,0,n); }
        StringBuilder s=new StringBuilder(); for(byte b:d.digest()) s.append(String.format(Locale.ROOT,"%02x",b&255)); return s.toString();
    }
    private static void closeQuietly(Closeable c) { if(c!=null) try {c.close();} catch(IOException ignored){} }
    @Override protected void onPause() { requestStop("activity_paused"); super.onPause(); }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=2 || result!=RESULT_OK || data==null || bundle==null) return;
        try (InputStream in=new FileInputStream(bundle); OutputStream out=getContentResolver().openOutputStream(data.getData())) {
            if(out==null) throw new IOException("No export stream"); copy(in,out);
            status.setText("Evidence ZIP exported. Review for private audio before sharing.");
        } catch(Exception e) { status.setText("Export failed: "+e); }
    }
}
