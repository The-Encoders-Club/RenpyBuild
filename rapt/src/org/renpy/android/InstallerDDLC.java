package org.renpy.android;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs the game files of Doki Doki Literature Club that the user provides
 * (ddlc-win.zip, from ddlc.moe). The app doesn't carry any of them.
 *
 * Only plain Java (no Android classes), so it can be tested on a PC.
 *
 * Only the official zips are accepted: the SHA-256 of the whole zip is checked first
 * (see {@link #OFFICIAL_ZIP_SHA256}), so a zip that was packed again or changed in any
 * way is rejected. Then each of the four .rpa files is copied to a temporary folder
 * while its SHA-256 is computed, and it is compared with the official one.
 *
 * If an official zip can't be read as a stream, it is copied to the temporary folder
 * and read through its index.
 */
public class InstallerDDLC {

    /** SHA-256 of the official zips of DDLC 1.1.1 that are accepted. */
    public static final String[] OFFICIAL_ZIP_SHA256 = new String[] {
            // ddlc-win.zip
            "2a3dd7969a06729a32ace0a6ece5f2327e29bdf460b8b39e6a8b0875e545632e",
            // ddlc-mac.zip
            "abc3d2fee9433ad454decd15d6cfd75634283c17aa3a6ac321952c601f7700ec",
    };

    /** Text of the last unexpected error of {@link #install}, to write it in the log. */
    public static volatile String lastError = null;

    /** Name of the file that says the installation finished. */
    public static final String MARKER_NAME = ".ddlc_verified";

    private static final String TEMP_DIR_NAME = ".ddlc_tmp";

    /** Extra space asked on top of the files, for the temporary copy. */
    private static final long SPACE_MARGIN = 32L * 1024 * 1024;

    /** One of the files of the original game that is installed. */
    public static final class RpaFile {
        public final String name;
        public final long size;
        public final String sha256;

        RpaFile(String name, long size, String sha256) {
            this.name = name;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    public static final RpaFile[] FILES = new RpaFile[] {
            new RpaFile("audio.rpa", 65683283L,
                    "121fedc50823e2a76d947025cc0f2dfa7c64b2454760b50091a64d1d36b7d2e7"),
            new RpaFile("images.rpa", 137750644L,
                    "6c3dccd4f35723ca1679b95710d4d09cec3d22439e24264bc6ff60d90640d393"),
            new RpaFile("fonts.rpa", 1831581L,
                    "d48beafa7e1f3171b0e8e312f857af0e7eb387ef1e524a5be2595d46652d2018"),
            new RpaFile("scripts.rpa", 2708885L,
                    "da7ba6d3cf9ec1ae666ec29ae07995a65d24cca400cd266e470deb55e03a51d4"),
    };

    public enum Result {
        /** All the files were installed. */
        OK,
        /** The zip is not an official DDLC (a file is missing or different). */
        NOT_OFFICIAL,
        /** The zip couldn't be read (damaged or cut). */
        UNREADABLE,
        /** The files couldn't be written in the game folder (the zip may be fine). */
        WRITE_FAILED,
        /** There isn't enough free space. */
        NO_SPACE,
        /** {@link Progress#isCancelled()} returned true. */
        CANCELLED
    }

    /** A zip that can be opened more than once. */
    public interface Source {
        InputStream open() throws IOException;
    }

    /** A failure while writing, so it isn't mistaken for a damaged zip. */
    private static final class WriteException extends IOException {
        WriteException(IOException cause) {
            super(cause.toString());
        }
    }

    public interface Progress {
        /** @param doneBytes bytes of the .rpa files already copied; @param totalBytes all of them */
        void onProgress(long doneBytes, long totalBytes);

        boolean isCancelled();
    }

    /** Total size of the files that get installed. */
    public static long totalSize() {
        long total = 0;
        for (RpaFile f : FILES) {
            total += f.size;
        }
        return total;
    }

    /**
     * True when the marker exists and the four files have exactly the expected size.
     * The marker alone isn't enough: the user could have deleted a file.
     */
    public static boolean isInstalled(File gameDir) {
        if (!new File(gameDir, MARKER_NAME).isFile()) {
            return false;
        }
        return hasFiles(gameDir);
    }

    /** True when the four files are in the folder with the expected size (no marker needed). */
    public static boolean hasFiles(File dir) {
        for (RpaFile f : FILES) {
            File file = new File(dir, f.name);
            if (!file.isFile() || file.length() != f.size) {
                return false;
            }
        }
        return true;
    }

    /**
     * Installs the four files in `gameDir` if the zip is one of the official ones.
     * No marker is written unless everything is right: the files are copied to a
     * temporary folder inside it and moved at the end.
     */
    public static Result install(Source source, File gameDir, Progress progress) {
        File tempDir = new File(gameDir, TEMP_DIR_NAME);
        lastError = null;
        deleteRecursively(tempDir);

        try {
            Result result = checkZip(source, progress);
            if (result != Result.OK) {
                return result;
            }

            if (!gameDir.isDirectory() && !gameDir.mkdirs()) {
                lastError = "Can't create " + gameDir;
                return Result.WRITE_FAILED;
            }

            if (gameDir.getUsableSpace() < totalSize() + SPACE_MARGIN) {
                return Result.NO_SPACE;
            }

            if (!tempDir.mkdirs()) {
                lastError = "Can't create " + tempDir;
                return Result.WRITE_FAILED;
            }

            Map<String, File> found = new HashMap<String, File>();
            String streamError = null;
            try {
                result = fromStream(open(source), tempDir, found, progress);
            } catch (WriteException e) {
                throw e;
            } catch (IOException e) {
                streamError = e.toString();
                result = Result.UNREADABLE;
            } catch (RuntimeException e) {
                // ZipInputStream throws these for some entry names
                streamError = e.toString();
                result = Result.UNREADABLE;
            }

            // A file that is there but is different won't get better with the index
            if (result == Result.UNREADABLE || (result == Result.NOT_OFFICIAL
                    && lastError != null && lastError.startsWith("Missing"))) {
                if (streamError == null) {
                    streamError = lastError;
                }
                lastError = null;
                found.clear();
                result = fromCopy(source, gameDir, tempDir, found, progress);
                if (result != Result.OK) {
                    lastError = "stream: " + streamError + "; copy: " + lastError;
                }
            }

            if (result == Result.OK) {
                result = moveFiles(tempDir, gameDir);
            }
            return result;

        } catch (WriteException e) {
            lastError = "write: " + e.getMessage();
            return gameDir.getUsableSpace() < SPACE_MARGIN ? Result.NO_SPACE : Result.WRITE_FAILED;
        } catch (IOException e) {
            lastError = e.toString();
            return Result.UNREADABLE;
        } catch (Exception e) {
            lastError = e.toString();
            return Result.UNREADABLE;
        } finally {
            deleteRecursively(tempDir);
        }
    }

    /** Reads the whole zip once and says if it is one of the official ones. */
    private static Result checkZip(Source source, Progress progress) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[1024 * 1024];
        long size = 0;

        InputStream in = open(source);
        try {
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (progress != null && progress.isCancelled()) {
                    return Result.CANCELLED;
                }
                digest.update(buffer, 0, read);
                size += read;
            }
        } finally {
            in.close();
        }

        String sha256 = toHex(digest.digest());
        for (String official : OFFICIAL_ZIP_SHA256) {
            if (official.equals(sha256)) {
                return Result.OK;
            }
        }
        // Written in the log: it tells a cut download from a different zip
        lastError = "Not an official zip: " + size + " bytes, sha256 " + sha256;
        return Result.NOT_OFFICIAL;
    }

    private static InputStream open(Source source) throws IOException {
        InputStream in = source.open();
        if (in == null) {
            throw new IOException("The file couldn't be opened");
        }
        return in;
    }

    /** Copies the four files to `tempDir`, going through the zip from the start. */
    private static Result fromStream(InputStream zip, File tempDir, Map<String, File> found,
            Progress progress) throws Exception {
        long[] done = new long[1];
        ZipInputStream zis = new ZipInputStream(new BufferedInputStream(zip, 1024 * 1024));
        try {
            ZipEntry entry;
            // Nothing else is needed after the fourth file. Stopping there also avoids the
            // entries that come after, some of which ZipInputStream can't read
            while (found.size() < FILES.length && (entry = zis.getNextEntry()) != null) {
                RpaFile expected = expectedFor(entry);
                if (expected == null || found.containsKey(expected.name)) {
                    continue;
                }
                Result result = copyEntry(zis, expected, tempDir, found, done, progress);
                if (result != Result.OK) {
                    return result;
                }
            }
        } finally {
            zis.close();
        }
        return checkAllFound(found);
    }

    /** Copies the whole zip to `tempDir` and reads the four files through its index. */
    private static Result fromCopy(Source source, File gameDir, File tempDir, Map<String, File> found,
            Progress progress) throws Exception {
        File copy = new File(tempDir, "source.zip");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long size = 0;
        byte[] buffer = new byte[1024 * 1024];

        InputStream in = open(source);
        try {
            OutputStream out = openOutput(copy);
            try {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (progress != null && progress.isCancelled()) {
                        return Result.CANCELLED;
                    }
                    write(out, buffer, read);
                    digest.update(buffer, 0, read);
                    size += read;
                }
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
        // Written in the log: it tells a cut or changed download from a reading problem
        String zipInfo = "zip of " + size + " bytes, sha256 " + toHex(digest.digest());

        if (gameDir.getUsableSpace() < totalSize() + SPACE_MARGIN) {
            return Result.NO_SPACE;
        }

        long[] done = new long[1];
        Result result;
        try {
            ZipFile zipFile = new ZipFile(copy);
            try {
                Enumeration<? extends ZipEntry> entries = zipFile.entries();
                while (found.size() < FILES.length && entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    RpaFile expected = expectedFor(entry);
                    if (expected == null || found.containsKey(expected.name)) {
                        continue;
                    }
                    InputStream data = zipFile.getInputStream(entry);
                    try {
                        result = copyEntry(data, expected, tempDir, found, done, progress);
                    } finally {
                        data.close();
                    }
                    if (result != Result.OK) {
                        lastError = lastError + " (" + zipInfo + ")";
                        return result;
                    }
                }
            } finally {
                zipFile.close();
            }
        } catch (ZipException e) {
            lastError = e + " (" + zipInfo + ")";
            return Result.UNREADABLE;
        }

        result = checkAllFound(found);
        if (result != Result.OK) {
            lastError = lastError + " (" + zipInfo + ")";
        }
        return result;
    }

    /** Copies one .rpa to `tempDir` and checks its size and SHA-256. */
    private static Result copyEntry(InputStream in, RpaFile expected, File tempDir, Map<String, File> found,
            long[] done, Progress progress) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        File target = new File(tempDir, expected.name);
        long total = totalSize();
        long written = 0;
        byte[] buffer = new byte[1024 * 1024];

        OutputStream out = openOutput(target);
        try {
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (progress != null && progress.isCancelled()) {
                    return Result.CANCELLED;
                }
                write(out, buffer, read);
                digest.update(buffer, 0, read);
                written += read;
                done[0] += read;
                if (progress != null) {
                    progress.onProgress(Math.min(done[0], total), total);
                }
            }
        } finally {
            out.close();
        }

        if (written != expected.size || !expected.sha256.equals(toHex(digest.digest()))) {
            lastError = "Different " + expected.name + ": " + written + " bytes, expected " + expected.size;
            return Result.NOT_OFFICIAL;
        }
        found.put(expected.name, target);
        return Result.OK;
    }

    private static Result checkAllFound(Map<String, File> found) {
        StringBuilder missing = new StringBuilder();
        for (RpaFile f : FILES) {
            if (!found.containsKey(f.name)) {
                missing.append(' ').append(f.name);
            }
        }
        if (missing.length() == 0) {
            return Result.OK;
        }
        lastError = "Missing:" + missing;
        return Result.NOT_OFFICIAL;
    }

    private static Result moveFiles(File tempDir, File gameDir) throws IOException {
        for (RpaFile f : FILES) {
            File target = new File(gameDir, f.name);
            if ((target.exists() && !target.delete()) || !new File(tempDir, f.name).renameTo(target)) {
                lastError = "Can't move " + f.name + " to " + gameDir;
                return Result.WRITE_FAILED;
            }
        }
        try {
            writeMarker(gameDir);
        } catch (IOException e) {
            throw new WriteException(e);
        }
        return Result.OK;
    }

    private static OutputStream openOutput(File file) throws WriteException {
        try {
            return new FileOutputStream(file);
        } catch (IOException e) {
            throw new WriteException(e);
        }
    }

    private static void write(OutputStream out, byte[] buffer, int length) throws WriteException {
        try {
            out.write(buffer, 0, length);
        } catch (IOException e) {
            throw new WriteException(e);
        }
    }

    /** SHA-256 of a whole stream, in lowercase hexadecimal. */
    public static String sha256(InputStream in, Progress progress, long totalBytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[1024 * 1024];
        long done = 0;
        int read;
        while ((read = in.read(buffer)) > 0) {
            if (progress != null && progress.isCancelled()) {
                return null;
            }
            digest.update(buffer, 0, read);
            done += read;
            if (progress != null) {
                progress.onProgress(done, totalBytes);
            }
        }
        return toHex(digest.digest());
    }

    /** The .rpa this entry is, or null. The path must end in "/game/<name>.rpa" or be "game/<name>.rpa". */
    private static RpaFile expectedFor(ZipEntry entry) {
        if (entry.isDirectory()) {
            return null;
        }
        String name = entry.getName().replace('\\', '/').toLowerCase(Locale.ROOT);
        for (RpaFile f : FILES) {
            String tail = "game/" + f.name;
            if (name.equals(tail) || name.endsWith("/" + tail)) {
                return f;
            }
        }
        return null;
    }

    private static void writeMarker(File gameDir) throws IOException {
        StringBuilder text = new StringBuilder();
        text.append("DDLC 1.1.1\n");
        for (RpaFile f : FILES) {
            text.append(f.name).append(' ').append(f.size).append(' ').append(f.sha256).append('\n');
        }
        File marker = new File(gameDir, MARKER_NAME);
        OutputStream out = new FileOutputStream(marker);
        try {
            out.write(text.toString().getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }
}
