package org.newmarais.recomp;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.Inflater;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Clean, zero-key PS3 local file & archive helper for New Marais Recomp:
 *   - PARAM.SFO parser & Title ID / Region validation
 *   - Decrypted ISO9660 / Joliet Level-3 reader & extractor (plus user-provided .dkey sidecar)
 *   - Already-decrypted EBOOT.elf & firmware .prx/.sprx import (requires NO keys)
 *   - Optional ExternalKeyStore loaded strictly from a user-supplied ps3_keys.txt file
 *     for local PS3UPDAT.PUP, local .pkg, and local SELF unpacking (zero keys or URLs bundled)
 */
public final class Ps3RomTools {

    public interface ProgressCallback {
        void onProgress(int percent, String status);
    }

    public static final class RomInfo {
        public final String titleId;
        public final String titleName;
        public final String appVer;
        public final String region;
        public final boolean isPsn;
        public final boolean isIso;
        public final boolean encryptedIso;
        public final String path;

        public RomInfo(String titleId, String titleName, String appVer, String region,
                       boolean isPsn, boolean isIso, boolean encryptedIso, String path) {
            this.titleId = titleId;
            this.titleName = titleName;
            this.appVer = appVer;
            this.region = region;
            this.isPsn = isPsn;
            this.isIso = isIso;
            this.encryptedIso = encryptedIso;
            this.path = path;
        }
    }

    /**
     * Optional user-supplied external key store (loaded from files/keys/ps3_keys.txt).
     * This application ships ZERO proprietary cryptographic keys.
     *
     * Supported keyfile format (one KEY=HEX entry per line, # comments ignored):
     *   SCEPKG_ERK=<64 hex>
     *   SCEPKG_RIV=<32 hex>
     *   PS3_GPKG_KEY=<32 hex>
     *   PSP_PKG_KEY=<32 hex>
     *   NP_KLIC_FREE=<32 hex>
     *   NP_KLIC_KEY=<32 hex>
     *   D1_KEY=<32 hex>
     *   D1_IV=<32 hex>
     *   APP:0x0010=<64 hex ERK>,<32 hex RIV>
     *   NPDRM:0x0010=<64 hex ERK>,<32 hex RIV>
     */
    public static final class ExternalKeyStore {
        private final Map<String, byte[]> singleKeys = new HashMap<>();
        private final Map<String, byte[][]> selfKeys = new HashMap<>();

        public static ExternalKeyStore empty() {
            return new ExternalKeyStore();
        }

        public static ExternalKeyStore loadFromFile(File f) throws IOException {
            ExternalKeyStore ks = new ExternalKeyStore();
            if (f == null || !f.isFile()) return ks;
            try (BufferedReader br = new BufferedReader(new FileReader(f))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String t = line.trim();
                    if (t.isEmpty() || t.startsWith("#") || t.startsWith(";") || t.startsWith("[")) continue;
                    int eq = t.indexOf('=');
                    if (eq <= 0) continue;
                    String k = t.substring(0, eq).trim().toUpperCase(Locale.US);
                    String v = t.substring(eq + 1).trim();
                    if (v.isEmpty()) continue;
                    if (k.contains(":")) {
                        String[] parts = v.split("[,\\s]+");
                        if (parts.length >= 2) {
                            String[] kp = k.split(":");
                            if (kp.length == 2) {
                                int rev = parseRevision(kp[1]);
                                if (rev >= 0) {
                                    byte[] erk = parseHexStrict(parts[0]);
                                    byte[] riv = parseHexStrict(parts[1]);
                                    if (erk != null && riv != null) {
                                        ks.selfKeys.put(kp[0] + ":" + rev, new byte[][]{erk, riv});
                                    }
                                }
                            }
                        }
                    } else {
                        byte[] val = parseHexStrict(v);
                        if (val != null) ks.singleKeys.put(k, val);
                    }
                }
            }
            return ks;
        }

        public int totalKeyCount() {
            return singleKeys.size() + selfKeys.size();
        }

        public boolean isEmpty() {
            return totalKeyCount() == 0;
        }

        public byte[] get(String name) {
            return singleKeys.get(name.toUpperCase(Locale.US));
        }

        public byte[][] getSelfKey(String type, int rev) {
            return selfKeys.get(type.toUpperCase(Locale.US) + ":" + rev);
        }

        private static int parseRevision(String s) {
            try {
                String t = s.trim().toLowerCase(Locale.US);
                if (t.startsWith("0x")) return Integer.parseInt(t.substring(2), 16);
                return Integer.parseInt(t, 16);
            } catch (Exception e) {
                return -1;
            }
        }

        private static byte[] parseHexStrict(String s) {
            String clean = s.replaceAll("[^0-9A-Fa-f]", "");
            if (clean.isEmpty() || (clean.length() & 1) != 0) return null;
            return hex(clean);
        }
    }

    private static final int ISO_SECTOR = 2048;
    private static final Map<String, String[]> KNOWN_TITLES = new HashMap<>();

    public static final Set<String> NEEDED_FW_SPRX = new HashSet<>(Arrays.asList(
        "sys/external/liblv2.sprx",
        "sys/external/libsre.sprx",
        "sys/external/libsysmodule.sprx"
    ));

    static {
        KNOWN_TITLES.put("BCUS98125", new String[]{"USA", "disc"});
        KNOWN_TITLES.put("BCES01143", new String[]{"Europe", "disc"});
        KNOWN_TITLES.put("BCES01144", new String[]{"Europe", "disc"});
        KNOWN_TITLES.put("BCES01229", new String[]{"Turkey", "disc"});
        KNOWN_TITLES.put("BCAS20181", new String[]{"Asia", "disc"});
        KNOWN_TITLES.put("NPUA80638", new String[]{"USA", "psn"});
        KNOWN_TITLES.put("NPEA00318", new String[]{"Europe", "psn"});
    }

    private Ps3RomTools() {}

    public static File getKeysFile(File dataDir) {
        return new File(new File(dataDir, "keys"), "ps3_keys.txt");
    }

    public static ExternalKeyStore loadUserKeys(File dataDir) {
        try {
            return ExternalKeyStore.loadFromFile(getKeysFile(dataDir));
        } catch (IOException e) {
            return ExternalKeyStore.empty();
        }
    }

    private static byte[] hex(String s) {
        int n = s.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static byte[] aesEcbEncrypt(byte[] key, byte[] data) throws IOException {
        try {
            Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
            return c.doFinal(data);
        } catch (Exception e) {
            throw new IOException("AES-ECB encrypt failed: " + e.getMessage(), e);
        }
    }

    private static byte[] aesEcbDecrypt(byte[] key, byte[] data) throws IOException {
        try {
            Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"));
            return c.doFinal(data);
        } catch (Exception e) {
            throw new IOException("AES-ECB decrypt failed: " + e.getMessage(), e);
        }
    }

    private static byte[] aesCbcDecrypt(byte[] key, byte[] iv, byte[] data) throws IOException {
        try {
            Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return c.doFinal(data);
        } catch (Exception e) {
            throw new IOException("AES-CBC decrypt failed: " + e.getMessage(), e);
        }
    }

    private static byte[] aesCtrCrypt(byte[] key, byte[] iv, byte[] data) throws IOException {
        try {
            Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return c.doFinal(data);
        } catch (Exception e) {
            throw new IOException("AES-CTR failed: " + e.getMessage(), e);
        }
    }

    // ---- PARAM.SFO parser --------------------------------------------------

    public static Map<String, String> parseSfo(byte[] b) throws IOException {
        if (b == null || b.length < 20 || b[0] != 0 || b[1] != 'P' || b[2] != 'S' || b[3] != 'F') {
            throw new IOException("Invalid PARAM.SFO header");
        }
        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        int keyOff = bb.getInt(8);
        int dataOff = bb.getInt(12);
        int count = bb.getInt(16);
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            int pos = 20 + i * 16;
            if (pos + 16 > b.length) break;
            int ko = bb.getShort(pos) & 0xFFFF;
            int fmt = bb.getShort(pos + 2) & 0xFFFF;
            int len = bb.getInt(pos + 4);
            int doff = bb.getInt(pos + 12);
            int ks = keyOff + ko;
            int ke = ks;
            while (ke < b.length && b[ke] != 0) ke++;
            String key = new String(b, ks, ke - ks, StandardCharsets.US_ASCII);
            int ds = dataOff + doff;
            if (ds + len > b.length) continue;
            if (fmt == 0x0404 && len >= 4) {
                out.put(key, String.valueOf(bb.getInt(ds)));
            } else {
                int end = ds + len;
                while (end > ds && b[end - 1] == 0) end--;
                out.put(key, new String(b, ds, end - ds, StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    public static RomInfo inspectRomFolder(File folder) throws IOException {
        File sfo = findSfoInFolder(folder);
        if (sfo == null) {
            throw new IOException("No PS3_GAME/PARAM.SFO found in " + folder.getAbsolutePath());
        }
        Map<String, String> m = parseSfo(readAllBytes(sfo));
        String titleId = m.getOrDefault("TITLE_ID", "").trim();
        String titleName = m.getOrDefault("TITLE", "Supported Title").trim();
        String appVer = m.getOrDefault("APP_VER", "01.00").trim();
        String[] known = KNOWN_TITLES.get(titleId);
        if (known == null) {
            throw new IOException("Unsupported TITLE_ID=" + titleId + " (expected BCUS98125 / BCES01143 / BCES01144 / BCES01229 / BCAS20181 / NPUA80638 / NPEA00318)");
        }
        File vfsRoot = sfo.getParentFile();
        if (vfsRoot != null && "PS3_GAME".equalsIgnoreCase(vfsRoot.getName())) {
            vfsRoot = vfsRoot.getParentFile();
        }
        return new RomInfo(titleId, titleName, appVer, known[0], "psn".equals(known[1]),
                false, false, vfsRoot != null ? vfsRoot.getAbsolutePath() : folder.getAbsolutePath());
    }

    private static File findSfoInFolder(File dir) {
        File[] cands = {
            new File(dir, "PS3_GAME/PARAM.SFO"),
            new File(dir, "disc/PS3_GAME/PARAM.SFO"),
            new File(dir, "PARAM.SFO"),
        };
        for (File f : cands) {
            if (f.isFile()) return f;
        }
        return null;
    }

    // ---- ISO9660 / Joliet Level-3 Reader & Extractor -----------------------

    private static final class IsoRegion {
        final long first, last;
        final boolean encrypted;
        IsoRegion(long f, long l, boolean e) { first = f; last = l; encrypted = e; }
    }

    private static final class IsoReader implements AutoCloseable {
        final RandomAccessFile raf;
        final long fileSize;
        final List<IsoRegion> regions;
        final byte[] aesKey; // null if decrypted

        IsoReader(File isoFile, File dkeyFile, ExternalKeyStore keys) throws IOException {
            this.raf = new RandomAccessFile(isoFile, "r");
            this.fileSize = raf.length();
            byte[] sec0 = new byte[ISO_SECTOR];
            raf.seek(0);
            raf.readFully(sec0);
            this.regions = parseRegions(sec0);
            boolean hasEnc = false;
            for (IsoRegion r : regions) if (r.encrypted) { hasEnc = true; break; }

            byte[] key = null;
            if (hasEnc) {
                String sig = new String(sec0, 0xF70, 16, StandardCharsets.US_ASCII);
                if ("Dncrypted 3K BLD".equals(sig) || "Decrypted 3K ISO".equals(sig)) {
                    key = null;
                } else if (dkeyFile != null && dkeyFile.isFile()) {
                    key = loadDkeyFile(dkeyFile);
                } else {
                    File near = findDkeyNear(isoFile);
                    if (near != null) {
                        key = loadDkeyFile(near);
                    } else if (("Encrypted 3K BLD".equals(sig) || "Encrypted 3K ISO".equals(sig))
                            && keys != null && keys.get("D1_KEY") != null && keys.get("D1_IV") != null) {
                        byte[] d1 = Arrays.copyOfRange(sec0, 0xF80, 0xF90);
                        key = d1ToKey(d1, keys.get("D1_KEY"), keys.get("D1_IV"));
                    }
                }
            }
            this.aesKey = key;
        }

        boolean needsKey() {
            for (IsoRegion r : regions) if (r.encrypted) return aesKey == null;
            return false;
        }

        boolean isEncrypted(long lba) {
            if (aesKey == null) return false;
            for (IsoRegion r : regions) {
                if (lba >= r.first && lba <= r.last) return r.encrypted;
            }
            return false;
        }

        byte[] readExtent(long lba, int size) throws IOException {
            int nsec = (size + ISO_SECTOR - 1) / ISO_SECTOR;
            if (nsec <= 0) return new byte[0];
            byte[] out = new byte[nsec * ISO_SECTOR];
            raf.seek(lba * ISO_SECTOR);
            int got = 0;
            while (got < out.length) {
                int r = raf.read(out, got, out.length - got);
                if (r <= 0) break;
                got += r;
            }
            if (aesKey != null) {
                byte[] iv = new byte[16];
                ByteBuffer ivb = ByteBuffer.wrap(iv).order(ByteOrder.BIG_ENDIAN);
                for (int i = 0; i < nsec; i++) {
                    long cur = lba + i;
                    if (isEncrypted(cur)) {
                        ivb.putInt(12, (int) cur);
                        byte[] sec = Arrays.copyOfRange(out, i * ISO_SECTOR, (i + 1) * ISO_SECTOR);
                        byte[] dec = aesCbcDecrypt(aesKey, iv, sec);
                        System.arraycopy(dec, 0, out, i * ISO_SECTOR, ISO_SECTOR);
                    }
                }
            }
            return Arrays.copyOf(out, size);
        }

        byte[] readSector(long lba) throws IOException {
            return readExtent(lba, ISO_SECTOR);
        }

        void copyExtent(long lba, long size, FileOutputStream out, long[] progressCounter,
                        long totalBytes, ProgressCallback cb) throws IOException {
            long done = 0;
            final int chunkSectors = 1024;
            while (done < size) {
                long left = size - done;
                int nsec = (int) Math.min(chunkSectors, (left + ISO_SECTOR - 1) / ISO_SECTOR);
                byte[] buf = readExtent(lba + done / ISO_SECTOR, nsec * ISO_SECTOR);
                int toWrite = (int) Math.min(buf.length, left);
                out.write(buf, 0, toWrite);
                done += toWrite;
                progressCounter[0] += toWrite;
                if (cb != null && totalBytes > 0) {
                    int pct = (int) Math.min(99, (progressCounter[0] * 100L) / totalBytes);
                    cb.onProgress(pct, String.format(Locale.US, "Extracting ISO (%.1f / %.1f GB)...",
                            progressCounter[0] / 1073741824.0, totalBytes / 1073741824.0));
                }
            }
        }

        @Override
        public void close() throws IOException {
            raf.close();
        }
    }

    private static byte[] d1ToKey(byte[] d1, byte[] d1Key, byte[] d1Iv) throws IOException {
        byte[] x = new byte[16];
        for (int i = 0; i < 16; i++) x[i] = (byte) (d1[i] ^ d1Iv[i]);
        return aesEcbEncrypt(d1Key, x);
    }

    private static List<IsoRegion> parseRegions(byte[] sec0) {
        ByteBuffer bb = ByteBuffer.wrap(sec0).order(ByteOrder.BIG_ENDIAN);
        int count = bb.getInt(0);
        if (count < 1 || count > 127) return Collections.emptyList();
        List<IsoRegion> out = new ArrayList<>();
        long first = 0;
        for (int i = 0; i < count * 2 - 1; i++) {
            int odd = i % 2;
            long last = (bb.getInt(12 + i * 4) & 0xFFFFFFFFL) - odd;
            if (last < first) return Collections.emptyList();
            out.add(new IsoRegion(first, last, odd == 1));
            first = last + 1;
        }
        return out;
    }

    private static File findDkeyNear(File isoFile) {
        File dir = isoFile.getParentFile();
        if (dir == null) return null;
        String base = isoFile.getName();
        int dot = base.lastIndexOf('.');
        String stem = dot > 0 ? base.substring(0, dot) : base;
        for (String ext : new String[]{".dkey", ".key", ".DKEY", ".KEY"}) {
            File f = new File(dir, stem + ext);
            if (f.isFile()) return f;
        }
        return null;
    }

    private static byte[] loadDkeyFile(File f) throws IOException {
        byte[] raw = readAllBytes(f);
        if (raw.length == 16) return raw;
        String s = new String(raw, StandardCharsets.US_ASCII).trim().replaceAll("[^0-9A-Fa-f]", "");
        if (s.length() >= 32) return hex(s.substring(0, 32));
        throw new IOException("Invalid .dkey/.key file: expected 16 raw bytes or 32 hex chars");
    }

    private static final class IsoEntry {
        final long extent;
        final long size;
        final int flags;
        final String name;
        IsoEntry(long e, long s, int fl, String n) { extent = e; size = s; flags = fl; name = n; }
    }

    private static byte[] findIsoRootRecord(IsoReader reader, boolean[] outJoliet) throws IOException {
        byte[] pvdRoot = null;
        byte[] jolietRoot = null;
        for (int lba = 16; lba < 64; lba++) {
            byte[] d = reader.readSector(lba);
            if (d.length < 190 || d[1] != 'C' || d[2] != 'D' || d[3] != '0' || d[4] != '0' || d[5] != '1') break;
            int type = d[0] & 0xFF;
            if (type == 255) break;
            if (type == 1 && pvdRoot == null) {
                pvdRoot = Arrays.copyOfRange(d, 156, 190);
            } else if (type == 2 && d[88] == 0x25 && d[89] == 0x2F
                    && (d[90] == 0x40 || d[90] == 0x43 || d[90] == 0x45)) {
                jolietRoot = Arrays.copyOfRange(d, 156, 190);
            }
        }
        if (jolietRoot != null) { outJoliet[0] = true; return jolietRoot; }
        if (pvdRoot != null) { outJoliet[0] = false; return pvdRoot; }
        throw new IOException("No ISO9660 volume descriptor found (ISO may be encrypted without a .dkey file)");
    }

    private static List<IsoEntry> parseIsoDir(IsoReader reader, long extent, int size, boolean joliet) throws IOException {
        byte[] data = reader.readExtent(extent, size);
        List<IsoEntry> list = new ArrayList<>();
        ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int pos = 0;
        while (pos < data.length) {
            int recLen = data[pos] & 0xFF;
            if (recLen == 0) {
                pos = ((pos / ISO_SECTOR) + 1) * ISO_SECTOR;
                continue;
            }
            if (pos + recLen > data.length || recLen < 34) break;
            long ext = bb.getInt(pos + 2) & 0xFFFFFFFFL;
            long sz = bb.getInt(pos + 10) & 0xFFFFFFFFL;
            int flags = data[pos + 25] & 0xFF;
            int nameLen = data[pos + 32] & 0xFF;
            if (pos + 33 + nameLen > data.length) break;
            if (nameLen == 1 && (data[pos + 33] == 0 || data[pos + 33] == 1)) {
                pos += recLen;
                continue;
            }
            String name = joliet
                    ? new String(data, pos + 33, nameLen, StandardCharsets.UTF_16BE)
                    : new String(data, pos + 33, nameLen, StandardCharsets.ISO_8859_1);
            int semi = name.indexOf(';');
            if (semi >= 0) name = name.substring(0, semi);
            if (name.endsWith(".")) name = name.substring(0, name.length() - 1);
            if (!name.isEmpty()) list.add(new IsoEntry(ext, sz, flags, name));
            pos += recLen;
        }
        return list;
    }

    private static List<IsoEntry> mergeMultiExtent(List<IsoEntry> raw) {
        return raw;
    }

    public static RomInfo inspectIso(File isoFile, File dkeyFile, ExternalKeyStore keys) throws IOException {
        try (IsoReader reader = new IsoReader(isoFile, dkeyFile, keys)) {
            if (reader.needsKey()) {
                return new RomInfo("", isoFile.getName(), "", "Encrypted ISO (needs .dkey)",
                        false, true, true, isoFile.getAbsolutePath());
            }
            boolean[] joliet = new boolean[1];
            byte[] root = findIsoRootRecord(reader, joliet);
            ByteBuffer rbb = ByteBuffer.wrap(root).order(ByteOrder.LITTLE_ENDIAN);
            List<IsoEntry> top = parseIsoDir(reader, rbb.getInt(2) & 0xFFFFFFFFL, rbb.getInt(10), joliet[0]);
            IsoEntry ps3Game = null;
            for (IsoEntry e : top) {
                if ((e.flags & 2) != 0 && "PS3_GAME".equalsIgnoreCase(e.name)) { ps3Game = e; break; }
            }
            if (ps3Game == null) throw new IOException("ISO does not contain a PS3_GAME folder");
            List<IsoEntry> gameFiles = parseIsoDir(reader, ps3Game.extent, (int) ps3Game.size, joliet[0]);
            IsoEntry sfoEntry = null;
            for (IsoEntry e : gameFiles) {
                if ((e.flags & 2) == 0 && "PARAM.SFO".equalsIgnoreCase(e.name)) { sfoEntry = e; break; }
            }
            if (sfoEntry == null) throw new IOException("PS3_GAME/PARAM.SFO missing inside ISO");
            Map<String, String> m = parseSfo(reader.readExtent(sfoEntry.extent, (int) sfoEntry.size));
            String titleId = m.getOrDefault("TITLE_ID", "").trim();
            String titleName = m.getOrDefault("TITLE", "Supported Title").trim();
            String appVer = m.getOrDefault("APP_VER", "01.00").trim();
            String[] known = KNOWN_TITLES.get(titleId);
            if (known == null) {
                throw new IOException("Unsupported ISO TITLE_ID=" + titleId);
            }
            return new RomInfo(titleId, titleName, appVer, known[0], "psn".equals(known[1]),
                    true, false, isoFile.getAbsolutePath());
        }
    }

    public static void extractIso(File isoFile, File dkeyFile, ExternalKeyStore keys, File outDir,
                                  ProgressCallback cb) throws IOException {
        try (IsoReader reader = new IsoReader(isoFile, dkeyFile, keys)) {
            if (reader.needsKey()) {
                throw new IOException("Encrypted ISO requires its matching .dkey file beside " + isoFile.getName());
            }
            boolean[] joliet = new boolean[1];
            byte[] root = findIsoRootRecord(reader, joliet);
            ByteBuffer rbb = ByteBuffer.wrap(root).order(ByteOrder.LITTLE_ENDIAN);
            long rootExt = rbb.getInt(2) & 0xFFFFFFFFL;
            int rootSz = rbb.getInt(10);

            long totalBytes = measureIsoDir(reader, rootExt, rootSz, joliet[0]);
            long[] progress = new long[1];
            if (!outDir.exists() && !outDir.mkdirs()) {
                throw new IOException("Could not create " + outDir.getAbsolutePath());
            }
            extractIsoDir(reader, rootExt, rootSz, joliet[0], outDir, progress, totalBytes, cb);
            if (cb != null) cb.onProgress(100, "ISO extraction complete");
        }
    }

    private static long measureIsoDir(IsoReader reader, long extent, int size, boolean joliet) throws IOException {
        long total = 0;
        for (IsoEntry e : parseIsoDir(reader, extent, size, joliet)) {
            if ((e.flags & 2) != 0) total += measureIsoDir(reader, e.extent, (int) e.size, joliet);
            else total += e.size;
        }
        return total;
    }

    private static void extractIsoDir(IsoReader reader, long extent, int size, boolean joliet,
                                      File dir, long[] progress, long totalBytes, ProgressCallback cb) throws IOException {
        if (!dir.exists()) dir.mkdirs();
        List<IsoEntry> entries = mergeMultiExtent(parseIsoDir(reader, extent, size, joliet));
        int i = 0;
        while (i < entries.size()) {
            IsoEntry e = entries.get(i);
            if ((e.flags & 2) != 0) {
                extractIsoDir(reader, e.extent, (int) e.size, joliet, new File(dir, e.name), progress, totalBytes, cb);
                i++;
            } else {
                List<IsoEntry> parts = new ArrayList<>();
                parts.add(e);
                i++;
                while (i < entries.size() && (entries.get(i).flags & 2) == 0
                        && entries.get(i).name.equals(e.name) && (parts.get(parts.size() - 1).flags & 0x80) != 0) {
                    parts.add(entries.get(i));
                    i++;
                }
                long combinedSize = 0;
                for (IsoEntry p : parts) combinedSize += p.size;
                File outFile = new File(dir, e.name);
                if (outFile.isFile() && outFile.length() == combinedSize) {
                    progress[0] += combinedSize;
                    continue;
                }
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    for (IsoEntry p : parts) {
                        reader.copyExtent(p.extent, p.size, fos, progress, totalBytes, cb);
                    }
                }
            }
        }
    }

    // ---- SELF / ELF Handler (No Keys Needed for Already-Decrypted ELF) -----

    private static final class SceSection {
        long dataOff, dataSize;
        int type, progIdx, encrypted, keyIdx, ivIdx, compressed;
    }

    private static final class SceMeta {
        final List<SceSection> sections;
        final List<byte[]> dkeys;
        SceMeta(List<SceSection> s, List<byte[]> k) { sections = s; dkeys = k; }
    }

    private static SceMeta parseSceMetadata(byte[] d, int off, int headerLen, byte[] info) throws IOException {
        for (int i = 16; i < 32; i++) if (info[i] != 0) throw new IOException("SELF metadata key check failed (check your external ps3_keys.txt)");
        for (int i = 48; i < 64; i++) if (info[i] != 0) throw new IOException("SELF metadata IV check failed (check your external ps3_keys.txt)");
        if (headerLen > d.length || headerLen < off + 0x60) throw new IOException("Bad SCE header length");
        byte[] key = Arrays.copyOfRange(info, 0, 16);
        byte[] iv = Arrays.copyOfRange(info, 32, 48);
        byte[] hdrs = aesCtrCrypt(key, iv, Arrays.copyOfRange(d, off + 0x40, headerLen));
        ByteBuffer bb = ByteBuffer.wrap(hdrs).order(ByteOrder.BIG_ENDIAN);
        int nsec = bb.getInt(12);
        int nkeys = bb.getInt(16);
        if (nsec <= 0 || nsec >= 256 || nkeys <= 0 || nkeys >= 1024 || 0x20 + nsec * 0x30 + nkeys * 0x10 > hdrs.length) {
            throw new IOException("Implausible SCE metadata (" + nsec + " sections, " + nkeys + " keys)");
        }
        List<SceSection> secs = new ArrayList<>(nsec);
        for (int i = 0; i < nsec; i++) {
            int p = 0x20 + i * 0x30;
            SceSection s = new SceSection();
            s.dataOff = bb.getLong(p);
            s.dataSize = bb.getLong(p + 8);
            s.type = bb.getInt(p + 16);
            s.progIdx = bb.getInt(p + 20);
            s.encrypted = bb.getInt(p + 32);
            s.keyIdx = bb.getInt(p + 36);
            s.ivIdx = bb.getInt(p + 40);
            s.compressed = bb.getInt(p + 44);
            secs.add(s);
        }
        int ko = 0x20 + nsec * 0x30;
        List<byte[]> dkeys = new ArrayList<>(nkeys);
        for (int i = 0; i < nkeys; i++) {
            dkeys.add(Arrays.copyOfRange(hdrs, ko + i * 16, ko + (i + 1) * 16));
        }
        return new SceMeta(secs, dkeys);
    }

    public static boolean isDecryptedElf(File f) {
        if (f == null || !f.isFile() || f.length() < 0x40) return false;
        byte[] hdr = new byte[4];
        try (FileInputStream fis = new FileInputStream(f)) {
            return fis.read(hdr) == 4 && hdr[0] == 0x7F && hdr[1] == 'E' && hdr[2] == 'L' && hdr[3] == 'F';
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Copies an already-decrypted ELF directly, or decrypts a SELF using the user's
     * optional ExternalKeyStore (loaded from user-supplied ps3_keys.txt).
     */
    public static void decryptSelf(File inFile, File outElf, ExternalKeyStore keys) throws IOException {
        byte[] d = readAllBytes(inFile);
        if (d.length >= 4 && d[0] == 0x7F && d[1] == 'E' && d[2] == 'L' && d[3] == 'F') {
            writeBytesAtomic(outElf, d);
            return;
        }
        if (d.length < 0x70 || d[0] != 'S' || d[1] != 'C' || d[2] != 'E' || d[3] != 0) {
            throw new IOException("Not a valid PS3 ELF or SELF file: " + inFile.getName());
        }
        if (keys == null || keys.isEmpty()) {
            throw new IOException(inFile.getName() + " is encrypted (SELF). Either provide an already-decrypted "
                    + "EBOOT.elf/.prx from your PC/console dump, or import your own ps3_keys.txt in Setup.");
        }
        ByteBuffer bb = ByteBuffer.wrap(d).order(ByteOrder.BIG_ENDIAN);
        int keyRev = bb.getShort(8) & 0xFFFF;
        int headerType = bb.getShort(10) & 0xFFFF;
        int metaOff = bb.getInt(12);
        int headerLen = (int) bb.getLong(16);
        if (headerType != 1) throw new IOException("SCE header type " + headerType + " is not a SELF");

        int appInfoOff = (int) bb.getLong(0x28);
        int elfOff     = (int) bb.getLong(0x30);
        int phdrOff    = (int) bb.getLong(0x38);
        int shdrOff    = (int) bb.getLong(0x40);
        int ctrlOff    = (int) bb.getLong(0x58);
        int ctrlSize   = (int) bb.getLong(0x60);

        int progType = bb.getInt(appInfoOff + 12);
        String typeName;
        if (progType == 1) typeName = "LV0";
        else if (progType == 2) typeName = "LV1";
        else if (progType == 3) typeName = "LV2";
        else if (progType == 4) typeName = "APP";
        else if (progType == 5) typeName = "ISO";
        else if (progType == 6) typeName = "LDR";
        else if (progType == 8) typeName = "NPDRM";
        else typeName = String.valueOf(progType);

        if (d[elfOff] != 0x7F || d[elfOff + 1] != 'E' || d[elfOff + 2] != 'L' || d[elfOff + 3] != 'F') {
            throw new IOException("Embedded ELF header missing in SELF");
        }
        long eShoff = bb.getLong(elfOff + 0x28);
        int ePhnum = bb.getShort(elfOff + 0x38) & 0xFFFF;
        int eShnum = bb.getShort(elfOff + 0x3C) & 0xFFFF;

        byte[] klic = null;
        if (ctrlOff > 0 && ctrlOff + ctrlSize <= d.length) {
            for (int i = ctrlOff; i <= ctrlOff + ctrlSize - 0x40; i++) {
                if (d[i] == 'N' && d[i + 1] == 'P' && d[i + 2] == 'D' && d[i + 3] == 0) {
                    int lic = bb.getInt(i + 8);
                    if (lic == 3) {
                        klic = keys.get("NP_KLIC_FREE");
                        if (klic == null) {
                            throw new IOException("Missing NP_KLIC_FREE in your external ps3_keys.txt");
                        }
                    } else if (lic == 1 || lic == 2) {
                        throw new IOException("Licensed PSN NPDRM SELF: please decrypt on PC or PS3 into EBOOT.elf first");
                    }
                    break;
                }
            }
        }

        int off = 0x20 + metaOff;
        byte[] info = Arrays.copyOfRange(d, off, off + 0x40);
        if ((keyRev & 0x8000) == 0) {
            byte[][] pair = keys.getSelfKey(typeName, keyRev);
            if (pair == null) {
                throw new IOException("Missing key " + typeName + ":0x"
                        + String.format(Locale.US, "%04X", keyRev) + " in your external ps3_keys.txt");
            }
            if (klic != null) {
                byte[] npKlicKey = keys.get("NP_KLIC_KEY");
                if (npKlicKey == null) throw new IOException("Missing NP_KLIC_KEY in your external ps3_keys.txt");
                byte[] k = aesEcbDecrypt(npKlicKey, klic);
                info = aesCbcDecrypt(k, new byte[16], info);
            }
            info = aesCbcDecrypt(pair[0], pair[1], info);
        }
        SceMeta meta = parseSceMetadata(d, off, headerLen, info);

        long maxEnd = 0x40L + (long) ePhnum * 0x38L;
        long[] phOffset = new long[ePhnum];
        long[] phFilesz = new long[ePhnum];
        for (int i = 0; i < ePhnum; i++) {
            int p = phdrOff + i * 0x38;
            phOffset[i] = bb.getLong(p + 8);
            phFilesz[i] = bb.getLong(p + 32);
            if (phOffset[i] + phFilesz[i] > maxEnd) maxEnd = phOffset[i] + phFilesz[i];
        }
        if (shdrOff > 0 && eShnum > 0) {
            long shEnd = eShoff + (long) eShnum * 0x40L;
            if (shEnd > maxEnd) maxEnd = shEnd;
        }
        if (maxEnd > 128L * 1024L * 1024L) throw new IOException("Decrypted ELF exceeds 128 MB");
        byte[] out = new byte[(int) maxEnd];
        System.arraycopy(d, elfOff, out, 0, 0x40);
        System.arraycopy(d, phdrOff, out, 0x40, ePhnum * 0x38);

        for (SceSection s : meta.sections) {
            if (s.type != 2) continue;
            if (s.progIdx < 0 || s.progIdx >= ePhnum) throw new IOException("SELF prog_idx out of range");
            byte[] blob = Arrays.copyOfRange(d, (int) s.dataOff, (int) (s.dataOff + s.dataSize));
            if (s.encrypted == 3) {
                blob = aesCtrCrypt(meta.dkeys.get(s.keyIdx), meta.dkeys.get(s.ivIdx), blob);
            }
            if (s.compressed == 2) {
                blob = zlibInflate(blob, (int) phFilesz[s.progIdx]);
            }
            int dstOff = (int) phOffset[s.progIdx];
            if (dstOff + blob.length > out.length) out = Arrays.copyOf(out, dstOff + blob.length);
            System.arraycopy(blob, 0, out, dstOff, blob.length);
        }
        if (shdrOff > 0 && eShnum > 0) {
            int shLen = eShnum * 0x40;
            if ((int) eShoff + shLen > out.length) out = Arrays.copyOf(out, (int) eShoff + shLen);
            System.arraycopy(d, shdrOff, out, (int) eShoff, shLen);
        }
        if (out.length < 0x40 || out[0] != 0x7F || out[1] != 'E' || out[2] != 'L' || out[3] != 'F') {
            throw new IOException("Decrypted ELF failed validation");
        }
        writeBytesAtomic(outElf, out);
    }

    private static byte[] zlibInflate(byte[] src, int expectedMax) throws IOException {
        Inflater inf = new Inflater();
        inf.setInput(src);
        ByteArrayOutputStream bos = new ByteArrayOutputStream(expectedMax > 0 ? expectedMax : src.length * 2);
        byte[] buf = new byte[65536];
        try {
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) break;
                } else {
                    bos.write(buf, 0, n);
                    if (expectedMax > 0 && bos.size() >= expectedMax) break;
                }
            }
        } catch (Exception e) {
            throw new IOException("zlib inflate failed: " + e.getMessage(), e);
        } finally {
            inf.end();
        }
        return bos.toByteArray();
    }

    // ---- Local .pkg Unpacker (User-Supplied Local File + Optional User Keys) ----

    private static byte[] pkgKeystream(String mode, byte[] riv, byte[] hdr60, long startBlock,
                                       int nBlocks, ExternalKeyStore keys) throws IOException {
        if ("finalized".equals(mode) || "psp".equals(mode)) {
            String keyName = "finalized".equals(mode) ? "PS3_GPKG_KEY" : "PSP_PKG_KEY";
            byte[] aesKey = keys != null ? keys.get(keyName) : null;
            if (aesKey == null) {
                throw new IOException("Unpacking a retail .pkg requires " + keyName + " in your external ps3_keys.txt "
                        + "(or unpack your update on PC and select the folder).");
            }
            BigInteger base = new BigInteger(1, riv).add(BigInteger.valueOf(startBlock));
            BigInteger mask = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE);
            byte[] ctrs = new byte[nBlocks * 16];
            for (int i = 0; i < nBlocks; i++) {
                BigInteger v = base.add(BigInteger.valueOf(i)).and(mask);
                byte[] vb = v.toByteArray();
                int len = Math.min(16, vb.length);
                int srcPos = vb.length - len;
                int dstPos = i * 16 + (16 - len);
                System.arraycopy(vb, srcPos, ctrs, dstPos, len);
            }
            return aesEcbEncrypt(aesKey, ctrs);
        }
        byte[] out = new byte[nBlocks * 16];
        byte[] blk = new byte[0x40];
        System.arraycopy(hdr60, 0, blk, 0x00, 8);
        System.arraycopy(hdr60, 0, blk, 0x08, 8);
        System.arraycopy(hdr60, 8, blk, 0x10, 8);
        System.arraycopy(hdr60, 8, blk, 0x18, 8);
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            ByteBuffer bb = ByteBuffer.wrap(blk).order(ByteOrder.BIG_ENDIAN);
            for (int i = 0; i < nBlocks; i++) {
                bb.putLong(0x38, startBlock + i);
                sha1.reset();
                byte[] d = sha1.digest(blk);
                System.arraycopy(d, 0, out, i * 16, 16);
            }
            return out;
        } catch (Exception e) {
            throw new IOException("PKG SHA-1 failed", e);
        }
    }

    private static byte[] pkgDecryptRange(RandomAccessFile raf, long dataOff, String mode,
                                          byte[] riv, byte[] hdr60, long start, int length,
                                          ExternalKeyStore keys) throws IOException {
        long sb = start / 16L;
        int off = (int) (start - sb * 16L);
        int total = off + length;
        byte[] raw = new byte[total];
        raf.seek(dataOff + sb * 16L);
        raf.readFully(raw);
        int nb = (total + 15) / 16;
        byte[] ks = pkgKeystream(mode, riv, hdr60, sb, nb, keys);
        byte[] dec = new byte[length];
        for (int i = 0; i < length; i++) dec[i] = (byte) (raw[off + i] ^ ks[off + i]);
        return dec;
    }

    public static int extractLocalPkg(File pkgFile, File outDir, ExternalKeyStore keys, ProgressCallback cb) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(pkgFile, "r")) {
            byte[] hdr = new byte[0xA0];
            raf.readFully(hdr);
            if (hdr[0] != 0x7F || hdr[1] != 'P' || hdr[2] != 'K' || hdr[3] != 'G') {
                throw new IOException("Not a PS3 PKG file: " + pkgFile.getName());
            }
            ByteBuffer bb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN);
            int rev = bb.getShort(4) & 0xFFFF;
            int itemCount = bb.getInt(0x14);
            long dataOff = bb.getLong(0x20);
            long dataSize = bb.getLong(0x28);
            byte[] riv = Arrays.copyOfRange(hdr, 0x70, 0x80);
            byte[] hdr60 = Arrays.copyOfRange(hdr, 0x60, 0xA0);

            int tblLen = (int) Math.min(dataSize, (long) itemCount * 0x20L + (1L << 20));
            String mode = (rev == 0) ? "debug" : "finalized";
            byte[] tbl = pkgDecryptRange(raf, dataOff, mode, riv, hdr60, 0, tblLen, keys);
            ByteBuffer tbb = ByteBuffer.wrap(tbl).order(ByteOrder.BIG_ENDIAN);

            if (!outDir.exists()) outDir.mkdirs();
            int count = 0;
            final int chunkSize = 2 * 1024 * 1024;
            for (int i = 0; i < itemCount; i++) {
                int p = i * 0x20;
                int nameOff = tbb.getInt(p);
                int nameSz = tbb.getInt(p + 4);
                long fileOff = tbb.getLong(p + 8);
                long fileSz = tbb.getLong(p + 16);
                int flags = tbb.getInt(p + 24);
                if (fileSz <= 0 || nameOff + nameSz > tbl.length) continue;
                String itemMode = "debug".equals(mode) ? "debug" : ((flags & 0x10000000) != 0 ? "psp" : "finalized");
                byte[] nameBytes = itemMode.equals(mode)
                        ? Arrays.copyOfRange(tbl, nameOff, nameOff + nameSz)
                        : pkgDecryptRange(raf, dataOff, itemMode, riv, hdr60, nameOff, nameSz, keys);
                String name = new String(nameBytes, StandardCharsets.US_ASCII).replace('\\', '/');
                if (name.contains("..")) continue;
                while (name.startsWith("/")) name = name.substring(1);
                if (name.isEmpty()) continue;

                File dst = new File(outDir, name);
                File parent = dst.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();

                try (FileOutputStream fos = new FileOutputStream(dst)) {
                    long done = 0;
                    while (done < fileSz) {
                        int n = (int) Math.min(chunkSize, fileSz - done);
                        byte[] piece = pkgDecryptRange(raf, dataOff, itemMode, riv, hdr60, fileOff + done, n, keys);
                        fos.write(piece);
                        done += n;
                    }
                }
                count++;
                if (cb != null) {
                    cb.onProgress((i * 100) / Math.max(1, itemCount),
                            "Unpacking " + pkgFile.getName() + " (" + count + "/" + itemCount + ")");
                }
            }
            return count;
        }
    }

    // ---- Local PS3UPDAT.PUP Firmware Extractor (Uses User-Supplied Keys) ----

    public static int extractLocalPupFirmware(File pupFile, File devFlashDir, ExternalKeyStore keys,
                                              ProgressCallback cb) throws IOException {
        byte[] erk = keys != null ? keys.get("SCEPKG_ERK") : null;
        byte[] riv = keys != null ? keys.get("SCEPKG_RIV") : null;
        if (erk == null || riv == null) {
            throw new IOException("Extracting PS3UPDAT.PUP requires SCEPKG_ERK and SCEPKG_RIV in your external ps3_keys.txt "
                    + "(or import already-extracted liblv2/libsre/libsysmodule .prx/.sprx files directly).");
        }
        try (RandomAccessFile raf = new RandomAccessFile(pupFile, "r")) {
            byte[] h = new byte[0x30];
            raf.readFully(h);
            if (!"SCEUF\0\0\0".equals(new String(h, 0, 8, StandardCharsets.US_ASCII))) {
                throw new IOException("Not a valid PS3UPDAT.PUP file");
            }
            ByteBuffer bb = ByteBuffer.wrap(h).order(ByteOrder.BIG_ENDIAN);
            int n = (int) bb.getLong(0x18);
            if (n <= 0 || n >= 256) throw new IOException("Invalid PUP entry count");

            byte[] tbl = new byte[n * 0x20];
            raf.readFully(tbl);
            ByteBuffer tbb = ByteBuffer.wrap(tbl).order(ByteOrder.BIG_ENDIAN);
            long updOff = -1, updLen = -1;
            for (int i = 0; i < n; i++) {
                if (tbb.getLong(i * 0x20) == 0x300L) {
                    updOff = tbb.getLong(i * 0x20 + 8);
                    updLen = tbb.getLong(i * 0x20 + 16);
                    break;
                }
            }
            if (updOff < 0) throw new IOException("PUP missing update_files.tar");

            int extracted = 0;
            long pos = 0;
            byte[] tarHdr = new byte[512];
            while (pos + 512 <= updLen && extracted < NEEDED_FW_SPRX.size()) {
                raf.seek(updOff + pos);
                raf.readFully(tarHdr);
                if (isAllZero(tarHdr)) break;
                String name = tarString(tarHdr, 0, 100);
                long size = tarOctal(tarHdr, 124, 12);
                pos += 512;
                long padded = ((size + 511) / 512) * 512;
                if (name.startsWith("dev_flash_") && name.contains(".tar.aa.")) {
                    if (cb != null) {
                        int pct = (int) Math.min(99, (pos * 100L) / Math.max(1L, updLen));
                        cb.onProgress(pct, "Scanning firmware " + name + "...");
                    }
                    byte[] pkgData = new byte[(int) size];
                    raf.seek(updOff + pos);
                    raf.readFully(pkgData);
                    byte[] innerTar = decryptPupPkgToTar(pkgData, erk, riv);
                    if (innerTar != null) {
                        extracted += extractNeededSprxFromTar(innerTar, devFlashDir, keys);
                    }
                }
                pos += padded;
            }
            if (extracted < NEEDED_FW_SPRX.size()) {
                throw new IOException("Only extracted " + extracted + "/3 required firmware modules from PUP");
            }
            return extracted;
        }
    }

    private static byte[] decryptPupPkgToTar(byte[] d, byte[] erk, byte[] riv) throws IOException {
        if (d.length < 0x40 || d[0] != 'S' || d[1] != 'C' || d[2] != 'E' || d[3] != 0) return null;
        ByteBuffer bb = ByteBuffer.wrap(d).order(ByteOrder.BIG_ENDIAN);
        int keyRev = bb.getShort(8) & 0xFFFF;
        int htype = bb.getShort(10) & 0xFFFF;
        int metaOff = bb.getInt(12);
        int headerLen = (int) bb.getLong(16);
        if (htype != 3) return null;
        int off = 0x20 + metaOff;
        byte[] info = Arrays.copyOfRange(d, off, off + 0x40);
        if ((keyRev & 0x8000) == 0) {
            info = aesCbcDecrypt(erk, riv, info);
        }
        SceMeta meta = parseSceMetadata(d, off, headerLen, info);
        List<byte[]> sections = new ArrayList<>();
        for (SceSection s : meta.sections) {
            byte[] blob = Arrays.copyOfRange(d, (int) s.dataOff, (int) (s.dataOff + s.dataSize));
            if (s.encrypted == 3) {
                blob = aesCtrCrypt(meta.dkeys.get(s.keyIdx), meta.dkeys.get(s.ivIdx), blob);
            }
            if (s.compressed == 2) blob = zlibInflate(blob, 0);
            if (blob.length >= 512 && "ustar".equals(new String(blob, 257, 5, StandardCharsets.US_ASCII))) {
                return blob;
            }
            sections.add(blob);
        }
        return sections.size() > 2 ? sections.get(2) : null;
    }

    private static int extractNeededSprxFromTar(byte[] tar, File devFlashDir, ExternalKeyStore keys) throws IOException {
        int found = 0;
        int pos = 0;
        while (pos + 512 <= tar.length) {
            if (isAllZero(tar, pos, 512)) break;
            String name = tarString(tar, pos, 100).replace('\\', '/');
            String prefix = tarString(tar, pos + 345, 155).replace('\\', '/');
            if (!prefix.isEmpty()) name = prefix + "/" + name;
            long size = tarOctal(tar, pos + 124, 12);
            pos += 512;
            int padded = (int) (((size + 511) / 512) * 512);
            while (name.startsWith("./")) name = name.substring(2);
            while (name.startsWith("/")) name = name.substring(1);
            if (name.startsWith("dev_flash/")) name = name.substring("dev_flash/".length());
            if (NEEDED_FW_SPRX.contains(name) && pos + size <= tar.length) {
                File dst = new File(devFlashDir, name);
                File parent = dst.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(dst)) {
                    fos.write(tar, pos, (int) size);
                }
                // Also decrypt to sibling .prx right away if user supplied SELF keys in ps3_keys.txt
                try {
                    File prx = new File(dst.getParentFile(), dst.getName().replace(".sprx", ".prx"));
                    decryptSelf(dst, prx, keys);
                } catch (IOException ignored) {
                }
                found++;
            }
            pos += padded;
        }
        return found;
    }

    private static boolean isAllZero(byte[] b) { return isAllZero(b, 0, b.length); }
    private static boolean isAllZero(byte[] b, int off, int len) {
        for (int i = 0; i < len; i++) if (b[off + i] != 0) return false;
        return true;
    }
    private static String tarString(byte[] b, int off, int max) {
        int end = off;
        while (end < off + max && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.US_ASCII).trim();
    }
    private static long tarOctal(byte[] b, int off, int max) {
        String s = tarString(b, off, max);
        return s.isEmpty() ? 0 : Long.parseLong(s, 8);
    }

    private static byte[] readAllBytes(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(f.length(), 16 * 1024 * 1024))) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static void writeBytesAtomic(File dst, byte[] data) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File tmp = new File(dst.getAbsolutePath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(data);
        }
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) throw new IOException("Failed to rename " + tmp.getName());
    }
}
