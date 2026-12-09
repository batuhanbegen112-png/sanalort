package top.niunaijun.blackbox.core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import top.niunaijun.blackbox.core.env.BEnvironment;

/**
 * Merkezi SANAL root yoneticisi (SanalOrt).
 *
 * Gercek root DEGILDIR. Linux uid'i 0 olmaz; sanal uygulamalar host uygulamanin uid'i ile calisir.
 * Sagladigi sey: sanal ortamdaki uygulamalarin "su" cagrilarini tek bir merkezi anahtara bagli
 * bir komut koprusune (vsu) yonlendirmek ve host'a ait izole bir ev/gecici dizin sunmaktir.
 * Durum bir dosya isaretcisidir ("enabled"); boylece tum sanal surecler ayni durumu gorur.
 */
public final class VirtualRoot {
    private VirtualRoot() {}

    public static final String[] SU_PATHS = {
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
            "/data/local/su", "/data/local/bin/su", "/data/local/xbin/su"
    };

    public static File dir() {
        return new File(BEnvironment.getVirtualRoot(), "vroot");
    }

    public static File suScript() {
        return new File(new File(dir(), "bin"), "su");
    }

    private static File marker() {
        return new File(dir(), "enabled");
    }

    public static boolean isEnabled() {
        try {
            return marker().exists() && suScript().exists();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Anahtari ac/kapat. Hata olursa IOException firlatir; sahte basari donmez. */
    public static synchronized void setEnabled(boolean enable) throws IOException {
        File root = dir();
        File bin = new File(root, "bin");
        if (!bin.isDirectory() && !bin.mkdirs()) throw new IOException("mkdirs failed: " + bin);
        new File(root, "home").mkdirs();
        new File(root, "tmp").mkdirs();
        writeScript(root);
        File m = marker();
        if (enable) {
            if (!m.exists() && !m.createNewFile()) throw new IOException("marker olusturulamadi");
        } else if (m.exists() && !m.delete()) {
            throw new IOException("marker silinemedi");
        }
    }

    private static void writeScript(File root) throws IOException {
        String r = root.getAbsolutePath();
        String sh = "#!/system/bin/sh\n"
                + "VR='" + r + "'\n"
                + "if [ ! -f \"$VR/enabled\" ]; then echo 'su: sanal root kapali' >&2; exit 1; fi\n"
                + "export HOME=\"$VR/home\" TMPDIR=\"$VR/tmp\"\n"
                + "export VROOT=1\n"
                + "case \"$1\" in\n"
                + "  -v|--version) echo 'SanalOrt-vsu 1.0 (sanal; uid degismez)'; exit 0;;\n"
                + "  -V) echo 1; exit 0;;\n"
                + "  --vinfo) echo \"gercek uid: $(id -u) (sanal root gercek uid 0 DEGILDIR)\"; exit 0;;\n"
                + "  -c) shift; exec /system/bin/sh -c \"$@\";;\n"
                + "  '') exec /system/bin/sh;;\n"
                + "  *) exec /system/bin/sh \"$@\";;\n"
                + "esac\n";
        File f = suScript();
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(sh.getBytes(StandardCharsets.UTF_8));
        }
        f.setReadable(true, false);
        f.setExecutable(true, false);
    }
}
