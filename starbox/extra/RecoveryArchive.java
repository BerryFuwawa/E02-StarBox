package com.e02.starbox.preview;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Portable recovery files. Reading settings never extracts or installs an APK. */
final class RecoveryArchive {
    static final String SETTINGS = "星匣设置备份.json";
    static final String INSTALLER = "E02-Starbox.apk";
    private static final int MAX_SETTINGS_BYTES = 32 * 1024;
    private static final byte[] GUIDE = (
            "如车机升级后找不到星匣，先从系统支持的安装入口安装本包内的 E02-Starbox.apk。\n"
            + "打开星匣，在「软件设置 → 设置备份 → 从文件恢复」选择恢复包或解压出来的星匣设置备份.json。\n"
            + "预览设置并确认恢复，随后在「升级后检查」核对权限。系统授权需要从车机设置重新核对。\n"
            + "请在手机、电脑或 U 盘留存一份恢复包。\n").getBytes(StandardCharsets.UTF_8);

    interface Destination {
        OutputStream open() throws IOException;
    }

    interface Source {
        InputStream open() throws IOException;
    }

    private RecoveryArchive() {}

    static void saveVerified(File installer, byte[] settings, Destination destination, Source saved)
            throws IOException {
        MessageDigest written = digest();
        OutputStream output = destination.open();
        if (output == null) throw new IOException("No recovery destination");
        try (ZipOutputStream archive = new ZipOutputStream(new DigestOutputStream(output, written))) {
            archive.setLevel(Deflater.NO_COMPRESSION);
            entry(archive, SETTINGS, settings);
            entry(archive, "恢复说明.txt", GUIDE);
            archive.putNextEntry(new ZipEntry(INSTALLER));
            try (FileInputStream input = new FileInputStream(installer)) {
                byte[] buffer = new byte[64 * 1024];
                for (int count; (count = input.read(buffer)) != -1; ) archive.write(buffer, 0, count);
            }
            archive.closeEntry();
        }

        MessageDigest readback = digest();
        try (InputStream input = saved.open()) {
            if (input == null) throw new IOException("Cannot read exported recovery archive");
            DigestInputStream stream = new DigestInputStream(input, readback);
            byte[] buffer = new byte[64 * 1024];
            while (stream.read(buffer) != -1) { }
        }
        if (!MessageDigest.isEqual(written.digest(), readback.digest())) {
            throw new IOException("Recovery archive readback differs");
        }
    }

    static String readSettings(InputStream input) throws IOException {
        BufferedInputStream stream = new BufferedInputStream(input);
        stream.mark(4);
        boolean zip = stream.read() == 'P' && stream.read() == 'K'
                && stream.read() == 3 && stream.read() == 4;
        stream.reset();
        if (!zip) return boundedText(stream);
        try (ZipInputStream archive = new ZipInputStream(stream)) {
            ZipEntry settings = archive.getNextEntry();
            if (settings == null || settings.isDirectory() || !SETTINGS.equals(settings.getName())) {
                throw new IllegalArgumentException("请选择星匣导出的恢复包，或解压后选择设置备份文件。");
            }
            return boundedText(archive);
        }
    }

    private static String boundedText(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        for (int count; (count = input.read(chunk)) != -1; ) {
            if (bytes.size() + count > MAX_SETTINGS_BYTES) {
                throw new IllegalArgumentException("设置备份过大，请选择星匣导出的文件。");
            }
            bytes.write(chunk, 0, count);
        }
        String text = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static void entry(ZipOutputStream archive, String filename, byte[] bytes) throws IOException {
        archive.putNextEntry(new ZipEntry(filename));
        archive.write(bytes);
        archive.closeEntry();
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
