package top.niunaijun.blackbox.utils;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Process;
import android.provider.MediaStore;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;

/**
 * Hata/log kaydi: cokmeleri dosyaya yazar, logcat'i surekli kaydeder,
 * ayarlardan tek bir ZIP olarak disari aktarir.
 * Klon uygulamalar host ile ayni UID'de calistigi icin logcat'te klonun loglari da gorunur.
 */
public final class DiagLog {
    private static final String TAG = "DiagLog";
    private static final long LIVE_MAX_BYTES = 4L * 1024 * 1024;
    private static final int KEEP_PREV = 3;

    private static volatile Thread.UncaughtExceptionHandler sOriginal;
    private static final AtomicBoolean sSessionStarted = new AtomicBoolean(false);
    private static volatile Throwable sLastLogged;

    private DiagLog() {}

    /** Baska hicbir handler kurulmadan once sistemin orijinal handler'ini sakla. */
    public static void captureOriginal() {
        if (sOriginal == null) {
            sOriginal = Thread.getDefaultUncaughtExceptionHandler();
        }
    }

    /** Diger tum handler'lardan SONRA cagrilir; hicbir cokmeyi sessizce yutmaz. */
    public static void installFinalHandler() {
        try {
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
                recordCrash(t, e);
                // Ana thread olursa surec zaten olu; gercek cokmeye izin ver ki hata gorunsun.
                boolean isMain = t != null && "main".equals(t.getName());
                Thread.UncaughtExceptionHandler orig = sOriginal;
                if (isMain && orig != null) {
                    orig.uncaughtException(t, e);
                }
                // Diger thread'lerde onceki davranis korunur (surec acik kalir) ama LOGLANIR.
            });
        } catch (Throwable ignored) {
        }
    }

    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), "diag");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** Cokme bilgisini hem logcat'e hem dosyaya yazar. */
    public static void recordCrash(Thread t, Throwable e) {
        try {
            if (e == null || e == sLastLogged) return;
            sLastLogged = e;
            String trace = Log.getStackTraceString(e);
            String proc = safeProcessName();
            String pkg = "?";
            try { pkg = BActivityThread.getAppPackageName(); } catch (Throwable ignored) {}
            Log.e("SanalOrtCrash", "UNCAUGHT in thread=" + (t != null ? t.getName() : "?")
                    + " proc=" + proc + " clone=" + pkg + "\n" + trace);

            Context c = BlackBoxCore.getContext();
            if (c == null) return;
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            File f = new File(dir(c), "crash_" + ts + "_pid" + Process.myPid() + ".txt");
            try (FileWriter w = new FileWriter(f)) {
                w.write("Zaman: " + new Date() + "\n");
                w.write("Surec: " + proc + " (pid " + Process.myPid() + ")\n");
                w.write("Klon paket: " + pkg + "\n");
                w.write("Thread: " + (t != null ? t.getName() : "?") + "\n\n");
                w.write(trace);
            }
        } catch (Throwable ignored) {
        }
    }

    private static String safeProcessName() {
        try {
            BufferedReader r = new BufferedReader(new FileReader0("/proc/self/cmdline"));
            String s = r.readLine();
            r.close();
            return s == null ? "?" : s.trim();
        } catch (Throwable e) {
            return "?";
        }
    }

    // kucuk yardimci: FileReader'i dogrudan kullanmak icin
    private static class FileReader0 extends InputStreamReader {
        FileReader0(String path) throws java.io.IOException {
            super(new FileInputStream(path));
        }
    }

    /** Sadece ana surecte cagrilir: onceki oturumun logunu kaydet, canli kaydi baslat. */
    public static void startSession(final Context ctx) {
        if (!sSessionStarted.compareAndSet(false, true)) return;
        Thread th = new Thread(() -> {
            try {
                File d = dir(ctx);
                // 1) Onceki oturumdan kalan logcat tamponu (cokme burada olur)
                String prev = runLogcatDump();
                if (prev != null && prev.length() > 0) {
                    String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                    writeText(new File(d, "prev_" + ts + ".txt"), prev);
                    prune(d, "prev_", KEEP_PREV);
                }
                // 2) Canli kayit
                liveCapture(new File(d, "live.txt"), new File(d, "live_old.txt"));
            } catch (Throwable t) {
                Log.w(TAG, "startSession: " + t);
            }
        }, "DiagLogSession");
        th.setDaemon(true);
        th.start();
    }

    private static void liveCapture(File live, File old) {
        String[][] attempts = {
                {"logcat", "-v", "threadtime", "-T", "1"},
                {"logcat", "-v", "threadtime"}
        };
        for (String[] cmd : attempts) {
            java.lang.Process p = null;
            try {
                long start = System.currentTimeMillis();
                p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                FileWriter w = new FileWriter(live, true);
                long size = live.length();
                String line;
                while ((line = r.readLine()) != null) {
                    w.write(line);
                    w.write('\n');
                    size += line.length() + 1;
                    if (size > LIVE_MAX_BYTES) {
                        w.flush();
                        w.close();
                        old.delete();
                        live.renameTo(old);
                        w = new FileWriter(live, false);
                        size = 0;
                    } else if (size % 4096 < line.length() + 1) {
                        w.flush();
                    }
                }
                w.close();
                if (System.currentTimeMillis() - start > 3000) return;
            } catch (Throwable t) {
                Log.w(TAG, "liveCapture: " + t);
            } finally {
                if (p != null) p.destroy();
            }
        }
    }

    private static String runLogcatDump() {
        String[][] attempts = {
                {"logcat", "-d", "-v", "threadtime", "-b", "main", "-b", "system", "-b", "crash"},
                {"logcat", "-d", "-v", "threadtime"}
        };
        for (String[] cmd : attempts) {
            java.lang.Process p = null;
            try {
                p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                StringBuilder sb = new StringBuilder();
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line).append('\n');
                    if (sb.length() > 6 * 1024 * 1024) break;
                }
                if (sb.length() > 0) return sb.toString();
            } catch (Throwable t) {
                Log.w(TAG, "runLogcatDump: " + t);
            } finally {
                if (p != null) p.destroy();
            }
        }
        return null;
    }

    private static void writeText(File f, String s) throws java.io.IOException {
        try (FileWriter w = new FileWriter(f)) { w.write(s); }
    }

    private static void prune(File d, final String prefix, int keep) {
        File[] fs = d.listFiles((dir, name) -> name.startsWith(prefix));
        if (fs == null || fs.length <= keep) return;
        Arrays.sort(fs, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                return a.lastModified() < b.lastModified() ? -1 : (a.lastModified() == b.lastModified() ? 0 : 1);
            }
        });
        for (int i = 0; i < fs.length - keep; i++) fs[i].delete();
    }

    public static int countCrashFiles(Context c) {
        File[] fs = dir(c).listFiles((dir, n) -> n.startsWith("crash_"));
        return fs == null ? 0 : fs.length;
    }

    public static void clear(Context c) {
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) if (!f.getName().equals("live.txt")) f.delete();
        File live = new File(dir(c), "live.txt");
        try { new FileWriter(live, false).close(); } catch (Throwable ignored) {}
    }

    private static String deviceInfo(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("SanalOrt log raporu\nZaman: ").append(new Date()).append('\n');
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Cihaz: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" / ").append(Build.DEVICE).append('\n');
        sb.append("ABI: ").append(Arrays.toString(Build.SUPPORTED_ABIS)).append('\n');
        sb.append("Fingerprint: ").append(Build.FINGERPRINT).append('\n');
        sb.append("Host paket: ").append(c.getPackageName()).append('\n');
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            sb.append("Surum: ").append(pi.versionName).append('\n');
        } catch (Throwable ignored) {}
        Runtime rt = Runtime.getRuntime();
        sb.append("Heap: ").append((rt.totalMemory() - rt.freeMemory()) / 1048576).append("/").append(rt.maxMemory() / 1048576).append(" MB\n");
        return sb.toString();
    }

    /** Tum loglari tek ZIP'te toplar (cache icinde). */
    public static File exportZip(Context c) throws Exception {
        File out = new File(c.getCacheDir(), "SanalOrt_logs_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".zip");
        List<File> files = new ArrayList<>();
        File[] fs = dir(c).listFiles();
        if (fs != null) Collections.addAll(files, fs);
        File[] old = new File(c.getFilesDir(), "crash_logs").listFiles();
        if (old != null) Collections.addAll(files, old);

        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
            putText(z, "info.txt", deviceInfo(c));
            String now = runLogcatDump();
            putText(z, "logcat_simdi.txt", now == null ? "(logcat okunamadi)" : now);
            for (File f : files) {
                if (!f.isFile()) continue;
                z.putNextEntry(new ZipEntry(f.getName()));
                try (InputStream in = new FileInputStream(f)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) z.write(buf, 0, n);
                }
                z.closeEntry();
            }
        }
        return out;
    }

    private static void putText(ZipOutputStream z, String name, String text) throws java.io.IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(text.getBytes("UTF-8"));
        z.closeEntry();
    }

    public static class SaveResult {
        public final Uri uri;       // paylasim icin (API 29+), yoksa null
        public final String where;  // kullaniciya gosterilecek konum
        SaveResult(Uri u, String w) { uri = u; where = w; }
    }

    /** ZIP'i Indirilenler (Downloads) klasorune kaydeder. */
    public static SaveResult saveToDownloads(Context c, File zip) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, zip.getName());
            v.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new java.io.IOException("MediaStore insert basarisiz");
            try (OutputStream o = c.getContentResolver().openOutputStream(uri);
                 InputStream in = new FileInputStream(zip)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
            return new SaveResult(uri, "Indirilenler/" + zip.getName());
        }
        File dst;
        try {
            File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            dl.mkdirs();
            dst = new File(dl, zip.getName());
            copy(zip, dst);
        } catch (Throwable t) {
            File ext = c.getExternalFilesDir(null);
            dst = new File(ext != null ? ext : c.getFilesDir(), zip.getName());
            copy(zip, dst);
        }
        return new SaveResult(null, dst.getAbsolutePath());
    }

    private static void copy(File a, File b) throws java.io.IOException {
        try (InputStream in = new FileInputStream(a); OutputStream o = new FileOutputStream(b)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
    }
}
