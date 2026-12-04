import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;

/** Verify all payload entries are unchanged and signed by exactly the pinned upload cert. */
class VerifyBundle {
    static String hash(InputStream in) throws Exception {
        var md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) != -1;) md.update(buf, 0, n);
        return HexFormat.of().formatHex(md.digest());
    }
    static boolean manifest(String name) { return name.equalsIgnoreCase("META-INF/MANIFEST.MF"); }
    static boolean signature(String name) {
        String s = name.toUpperCase(Locale.ROOT);
        if (!s.startsWith("META-INF/")) return false;
        s = s.substring(9);
        return !s.contains("/") && (s.endsWith(".SF") || s.endsWith(".RSA") || s.endsWith(".DSA") || s.endsWith(".EC") || s.startsWith("SIG-"));
    }
    static Map<String,String> scan(Path path, String expected) throws Exception {
        var payload = new TreeMap<String,String>();
        var names = new HashSet<String>();
        try (var jar = new JarFile(path.toFile(), true)) {
            for (var entries = jar.entries(); entries.hasMoreElements();) {
                var e = entries.nextElement(); String name = e.getName();
                if (!names.add(name)) throw new SecurityException("duplicate ZIP entry: " + name);
                if (e.isDirectory()) continue;
                if (signature(name)) {
                    if (expected == null) throw new SecurityException("input already contains signature metadata");
                    continue;
                }
                if (manifest(name)) continue;
                try (var in = jar.getInputStream(e)) { payload.put(name, hash(in)); }
                if (expected != null) {
                    var signers = e.getCodeSigners();
                    if (signers == null || signers.length != 1) throw new SecurityException("missing or multiple signers: " + name);
                    var cert = signers[0].getSignerCertPath().getCertificates().get(0);
                    String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
                    if (!actual.equals(expected)) throw new SecurityException("certificate mismatch: " + name);
                }
            }
        }
        if (!payload.containsKey("BundleConfig.pb") || !payload.containsKey("base/manifest/AndroidManifest.xml")) throw new SecurityException("missing required bundle entries");
        return payload;
    }
    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("unsigned")) {
            System.out.println("Unsigned bundle payload entries: " + scan(Path.of(args[1]), null).size());
            return;
        }
        if (args.length != 3 || !args[2].matches("[0-9a-f]{64}")) throw new IllegalArgumentException("unsigned.aab signed.aab expected-certificate-sha256");
        var original = scan(Path.of(args[0]), null);
        var signed = scan(Path.of(args[1]), args[2]);
        if (!original.equals(signed)) throw new SecurityException("signed bundle payload differs from unsigned input");
        System.out.println("Verified payload entries: " + signed.size());
        System.out.println("Upload certificate SHA-256: " + args[2]);
    }
}
