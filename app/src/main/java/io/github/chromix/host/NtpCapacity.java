// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.host;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Match Chromium features in the installed APK in a single read-only pass. Never invoke a native address. */
final class NtpCapacity {
    static final String FEATURE = "NtpShortcutsRedesign";
    static final String PARAM = "max_shortcuts_in_expanded_state";
    static final String SITE_SEARCH_FEATURE = "OmniboxSiteSearch";
    private static final int HEADER = 4096;
    private static final int STRINGS = 4 << 20;
    private static final int MAX_DATA = 8 << 20;
    private static final int PT_LOAD = 1, PT_NOTE = 4, PT_GNU_RELRO = 0x6474e552;

    record ScanResult(String capacityBuild, String siteSearchBuild) {
        static final ScanResult EMPTY = new ScanResult("", "");
    }

    private NtpCapacity() {}

    // At startup recheck the build ID from the first page only, even after a fast cache hit.
    static boolean current(File apk, String build) {
        return build != null && !build.isEmpty() && build.equals(read(apk, false).capacityBuild());
    }

    static String scan(File apk) {
        return read(apk, true).capacityBuild();
    }

    static ScanResult scanAll(File apk) {
        return read(apk, true);
    }

    private static ScanResult read(File apk, boolean scan) {
        try (var zip = new ZipFile(apk)) {
            var entry = zip.getEntry("lib/arm64-v8a/libchrome.so");
            if (entry == null || entry.getMethod() != ZipEntry.STORED) return ScanResult.EMPTY;
            try (var in = new DataInputStream(zip.getInputStream(entry))) {
                return inspect(in, entry.getSize(), scan);
            }
        } catch (IOException | RuntimeException failure) {
            return ScanResult.EMPTY;
        }
    }

    private record Segment(long offset, long address, int size) {
        boolean contains(long pointer, int length) {
            return pointer >= address && pointer - address <= size - length;
        }
    }

    private static ScanResult inspect(DataInputStream in, long length, boolean scan) throws IOException {
        var h = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN);
        in.readFully(h.array());
        if (h.getInt(0) != 0x464c457f || h.get(4) != 2 || h.get(5) != 1
                || h.getShort(16) != 3 || h.getShort(18) != 183
                || h.getLong(32) != 64 || h.getShort(54) != 56) return ScanResult.EMPTY;
        int count = h.getShort(56);
        if (count < 1 || count > (HEADER - 64) / 56) return ScanResult.EMPTY;
        var writable = new ArrayList<Segment>();
        Segment relro = null;
        String build = "";
        int prefix = 0, total = 0;
        for (int i = 0, p = 64; i < count; i++, p += 56) {
            int type = h.getInt(p), flags = h.getInt(p + 4);
            long offset = h.getLong(p + 8), address = h.getLong(p + 16), size = h.getLong(p + 32);
            if (size < 0 || size > Integer.MAX_VALUE || offset < 0 || offset > length - size
                    || address < 0 || address > Long.MAX_VALUE - size) return ScanResult.EMPTY;
            var segment = new Segment(offset, address, (int) size);
            if (type == PT_NOTE && offset <= HEADER - size) {
                for (int note = (int) offset; note <= offset + size - 12;) {
                    int name = h.getInt(note), desc = h.getInt(note + 4);
                    if (name < 0 || desc < 0 || name > HEADER || desc > HEADER) return ScanResult.EMPTY;
                    int next = note + 12 + ((name + 3) & ~3) + ((desc + 3) & ~3);
                    if (next > offset + size) return ScanResult.EMPTY;
                    if (name == 4 && desc == 20 && h.getInt(note + 8) == 3
                            && h.getInt(note + 12) == 0x00554e47) {
                        if (!build.isEmpty()) return ScanResult.EMPTY;
                        var hex = new StringBuilder(40);
                        for (int n = note + 16; n < next; n++)
                            hex.append(Integer.toHexString(256 | (h.get(n) & 255)), 1, 3);
                        build = hex.toString();
                    }
                    note = next;
                }
            } else if (type == PT_LOAD && flags == 5 && offset == 0 && address == 0) {
                prefix = Math.min(STRINGS, segment.size);
            } else if (type == PT_LOAD && flags == 6 && size > 0) {
                if (size > MAX_DATA - total) return ScanResult.EMPTY;
                total += segment.size;
                writable.add(segment);
            } else if (type == PT_GNU_RELRO) {
                if (relro != null || size > MAX_DATA || (address & 7) != 0) return ScanResult.EMPTY;
                relro = segment;
            }
        }
        if (prefix < HEADER || relro == null || build.isEmpty() || build.matches("0+")) return ScanResult.EMPTY;
        if (!scan) return new ScanResult(build, build);
        byte[] names = java.util.Arrays.copyOf(h.array(), prefix);
        in.readFully(names, HEADER, prefix - HEADER);
        long position = prefix;
        var data = new ArrayList<ByteBuffer>();
        for (Segment segment : writable) {
            if (segment.offset < position) return ScanResult.EMPTY;
            while (position < segment.offset) {
                long skipped = in.skip(segment.offset - position);
                if (skipped <= 0) return ScanResult.EMPTY;
                position += skipped;
            }
            var bytes = ByteBuffer.allocate(segment.size).order(ByteOrder.LITTLE_ENDIAN);
            in.readFully(bytes.array());
            data.add(bytes);
            position += segment.size;
        }
        // FeatureParam = Feature*, name, default value, optional cache getter.
        // The Feature itself can be in a different PT_LOAD, with a different file/VA delta.
        int capacityMatches = 0;
        boolean capacityValid = true;
        int siteSearchMatches = 0;
        for (int i = 0; i < writable.size(); i++) {
            Segment s = writable.get(i);
            if (!s.contains(relro.address, relro.size) || relro.offset - s.offset != relro.address - s.address)
                continue;
            ByteBuffer params = data.get(i);
            int start = (int) (relro.address - s.address);
            for (int p = start; p <= start + relro.size - 8; p += 8) {
                if (named(names, params.getLong(p), SITE_SEARCH_FEATURE)) siteSearchMatches++;
                if (capacityValid && p <= start + relro.size - 32 && named(names, params.getLong(p + 8), PARAM)) {
                    if (++capacityMatches != 1 || params.getLong(p + 16) != 20 || params.getLong(p + 24) != 0) {
                        capacityValid = false;
                        continue;
                    }
                    long feature = params.getLong(p);
                    if ((feature & 7) != 0) {
                        capacityValid = false;
                        continue;
                    }
                    int owners = 0;
                    for (int j = 0; j < writable.size(); j++) {
                        Segment owner = writable.get(j);
                        if (!owner.contains(feature, 16)) continue;
                        long name = data.get(j).getLong((int) (feature - owner.address));
                        if (++owners != 1 || !named(names, name, FEATURE)) {
                            capacityValid = false;
                            break;
                        }
                    }
                    if (owners != 1) capacityValid = false;
                }
            }
        }
        String capacityBuild = capacityValid && capacityMatches == 1 ? build : "";
        String siteSearchBuild = siteSearchMatches == 1 ? build : "";
        return new ScanResult(capacityBuild, siteSearchBuild);
    }

    private static boolean named(byte[] bytes, long address, String name) {
        if (address < HEADER || address >= bytes.length - name.length()) return false;
        int start = (int) address;
        for (int i = 0; i < name.length(); i++) if (bytes[start + i] != name.charAt(i)) return false;
        return bytes[start + name.length()] == 0;
    }
}
