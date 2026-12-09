package com.prdmanage.module.file;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

final class AttachmentZipDirectory {
    private static final int END_SIGNATURE = 0x06054b50;
    private static final int ZIP64_LOCATOR_SIGNATURE = 0x07064b50;
    private static final int ZIP64_END_SIGNATURE = 0x06064b50;
    private static final int DIRECTORY_SIGNATURE = 0x02014b50;
    private static final int END_SIZE = 22;
    private static final int ENTRY_SIZE = 46;
    static final int MAX_ENTRIES = 10_000;

    private AttachmentZipDirectory() {
    }

    /** Verify the entry count before ZipSecureFile allocates its central directory index. */
    static void check(Path path) throws IOException {
        try (var channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            long size = channel.size();
            int tailSize = (int) Math.min(size, END_SIZE + 0xffff + 20);
            long tailStart = size - tailSize;
            var tail = ByteBuffer.allocate(tailSize).order(ByteOrder.LITTLE_ENDIAN);
            read(channel, tail, tailStart);
            int end = directoryEnd(tail);
            int locator = end - 20;
            var directory = locator >= 0 && tail.getInt(locator) == ZIP64_LOCATOR_SIGNATURE
                    ? zip64Directory(channel, tail, locator, tailStart) : zipDirectory(tail, end, tailStart);
            if (directory.entries() <= 0 || directory.entries() > MAX_ENTRIES || directory.offset() < 0
                    || directory.size() < 0 || directory.size() != directory.end() - directory.offset()) {
                throw FileErrors.invalidFormat();
            }
            verifyEntries(channel, directory);
        }
    }

    private static Directory zipDirectory(ByteBuffer tail, int end, long tailStart) {
        int entries = unsignedShort(tail, end + 10);
        if (tail.getInt(end + 4) != 0 || unsignedShort(tail, end + 8) != entries) throw FileErrors.invalidFormat();
        return new Directory(entries, Integer.toUnsignedLong(tail.getInt(end + 12)),
                Integer.toUnsignedLong(tail.getInt(end + 16)), tailStart + end);
    }

    private static Directory zip64Directory(FileChannel channel, ByteBuffer tail, int locator, long tailStart)
            throws IOException {
        long end = tail.getLong(locator + 8);
        if (tail.getInt(locator + 4) != 0 || tail.getInt(locator + 16) != 1 || end < 0
                || end > tailStart + locator - 56) {
            throw FileErrors.invalidFormat();
        }
        var record = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN);
        read(channel, record, end);
        long entries = record.getLong(32);
        if (record.getInt(0) != ZIP64_END_SIGNATURE || record.getLong(4) != tailStart + locator - end - 12
                || record.getLong(16) != 0 || record.getLong(24) != entries) {
            throw FileErrors.invalidFormat();
        }
        return new Directory(entries, record.getLong(40), record.getLong(48), end);
    }

    private static int directoryEnd(ByteBuffer tail) {
        for (int offset = tail.limit() - END_SIZE; offset >= 0; offset--) {
            if (tail.getInt(offset) != END_SIGNATURE) continue;
            if (offset + END_SIZE + unsignedShort(tail, offset + 20) == tail.limit()) return offset;
            throw FileErrors.invalidFormat();
        }
        throw FileErrors.invalidFormat();
    }

    private static void verifyEntries(FileChannel channel, Directory directory) throws IOException {
        var entry = ByteBuffer.allocate(ENTRY_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        long offset = directory.offset();
        long end = directory.end();
        for (int index = 0; index < directory.entries(); index++) {
            if (offset + ENTRY_SIZE > end) throw FileErrors.invalidFormat();
            read(channel, entry, offset);
            if (entry.getInt(0) != DIRECTORY_SIGNATURE) throw FileErrors.invalidFormat();
            offset += ENTRY_SIZE + unsignedShort(entry, 28) + unsignedShort(entry, 30) + unsignedShort(entry, 32);
        }
        if (offset != end) throw FileErrors.invalidFormat();
    }

    private static void read(FileChannel channel, ByteBuffer buffer, long offset) throws IOException {
        buffer.clear();
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, offset + buffer.position()) <= 0) throw FileErrors.invalidFormat();
        }
        buffer.flip();
    }

    private static int unsignedShort(ByteBuffer buffer, int offset) {
        return Short.toUnsignedInt(buffer.getShort(offset));
    }

    private record Directory(long entries, long size, long offset, long end) {
    }
}
