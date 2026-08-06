package com.sec.alert.admin.upgrade;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class UpgradePackageFixtures {
    static final byte[] BACKEND_BYTES = "test-backend-jar".getBytes(StandardCharsets.UTF_8);

    private UpgradePackageFixtures() {
    }

    static Path validPackage(ObjectMapper objectMapper, Path directory, String packageId) throws Exception {
        return packageFile(objectMapper, directory, packageId, Map.of(), validWebArchive(), Map.of());
    }

    static Path signedPackage(ObjectMapper objectMapper, Path directory, String packageId,
                              PrivateKey privateKey) throws Exception {
        byte[] webArchive = validWebArchive();
        Map<String, Object> manifest = validManifest(packageId, webArchive);
        byte[] manifestBytes = objectMapper.writeValueAsBytes(manifest);
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(privateKey);
        signer.update(manifestBytes);
        byte[] encodedSignature = (Base64.getEncoder().encodeToString(signer.sign()) + "\n")
                .getBytes(StandardCharsets.US_ASCII);
        return writePackage(directory, manifestBytes, webArchive, Map.of("manifest.sig", encodedSignature));
    }

    static Path packageFile(ObjectMapper objectMapper, Path directory, String packageId,
                            Map<String, Object> manifestOverrides, byte[] webArchive,
                            Map<String, byte[]> extraEntries) throws Exception {
        Files.createDirectories(directory);
        Map<String, Object> manifest = validManifest(packageId, webArchive);
        manifest.putAll(manifestOverrides);
        byte[] manifestBytes = objectMapper.writeValueAsBytes(manifest);

        return writePackage(directory, manifestBytes, webArchive, extraEntries);
    }

    private static Path writePackage(Path directory, byte[] manifestBytes, byte[] webArchive,
                                     Map<String, byte[]> extraEntries) throws Exception {
        Path output = Files.createTempFile(directory, "upgrade-", ".zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(output), StandardCharsets.UTF_8)) {
            putZipEntry(zip, "manifest.json", manifestBytes);
            putZipEntry(zip, "backend/security-alert-platform.jar", BACKEND_BYTES);
            putZipEntry(zip, "web.tar.gz", webArchive);
            for (Map.Entry<String, byte[]> entry : extraEntries.entrySet()) {
                putZipEntry(zip, entry.getKey(), entry.getValue());
            }
        }
        return output;
    }

    static byte[] validWebArchive() throws IOException {
        return webArchive(Map.of(
                "index.html", "<!doctype html><title>upgrade-test</title>".getBytes(StandardCharsets.UTF_8),
                "assets/app.js", "console.log('ok')".getBytes(StandardCharsets.UTF_8)));
    }

    static byte[] webArchiveWithoutIndex() throws IOException {
        return webArchive(Map.of(
                "assets/app.js", "console.log('missing index')".getBytes(StandardCharsets.UTF_8)));
    }

    static byte[] traversalWebArchive() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("index.html", "valid index".getBytes(StandardCharsets.UTF_8));
        entries.put("../outside.txt", "must not escape".getBytes(StandardCharsets.UTF_8));
        return webArchive(entries);
    }

    private static Map<String, Object> validManifest(String packageId, byte[] webArchive) throws Exception {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("schemaVersion", 1);
        manifest.put("packageId", packageId);
        manifest.put("version", "V1.1.0");
        manifest.put("compatibleFrom", List.of("V1.0.0"));
        manifest.put("releaseNotes", "Verifier unit-test package");
        manifest.put("targetOs", "any");
        manifest.put("targetArch", "any");
        manifest.put("minFreeSpaceBytes", 0);
        manifest.put("databaseMigration", false);
        manifest.put("changes", List.of(Map.of(
                "action", "MODIFY",
                "path", "backend/security-alert-platform.jar",
                "summary", "Replace test backend")));
        manifest.put("backendSha256", sha256(BACKEND_BYTES));
        manifest.put("webSha256", sha256(webArchive));
        return manifest;
    }

    private static byte[] webArchive(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GzipCompressorOutputStream gzip = new GzipCompressorOutputStream(compressed);
             TarArchiveOutputStream tar = new TarArchiveOutputStream(gzip)) {
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_ERROR);
            for (Map.Entry<String, byte[]> item : entries.entrySet()) {
                TarArchiveEntry entry = new TarArchiveEntry(item.getKey());
                entry.setSize(item.getValue().length);
                tar.putArchiveEntry(entry);
                tar.write(item.getValue());
                tar.closeArchiveEntry();
            }
            tar.finish();
        }
        return compressed.toByteArray();
    }

    private static void putZipEntry(ZipOutputStream zip, String name, byte[] content) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        zip.putNextEntry(entry);
        zip.write(content);
        zip.closeEntry();
    }

    private static String sha256(byte[] value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
    }
}
