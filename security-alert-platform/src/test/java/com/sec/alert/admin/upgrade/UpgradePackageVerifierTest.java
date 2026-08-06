package com.sec.alert.admin.upgrade;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.admin.upgrade.UpgradePackageVerifier.VerifiedPackage;
import com.sec.alert.core.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpgradePackageVerifierTest {
    @TempDir
    Path temporaryDirectory;

    private ObjectMapper objectMapper;
    private UpgradeProperties properties;
    private UpgradePackageVerifier verifier;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        properties = new UpgradeProperties();
        properties.setMaxPackageBytes(10 * 1024 * 1024);
        properties.setMaxWebBytes(10 * 1024 * 1024);
        properties.setMaxWebEntries(100);
        properties.setMinimumFreeBytes(0);
        verifier = new UpgradePackageVerifier(objectMapper, properties);
    }

    @Test
    void acceptsValidUnsignedPackageWhenSignatureIsOptional() throws Exception {
        Path packageFile = UpgradePackageFixtures.validPackage(objectMapper, temporaryDirectory, "release-1.1.0");

        VerifiedPackage result = verifier.verify(packageFile);

        assertEquals(1, result.schemaVersion());
        assertEquals("release-1.1.0", result.packageId());
        assertEquals("V1.1.0", result.version());
        assertEquals(List.of("V1.0.0"), result.compatibleFrom());
        assertEquals("any", result.targetOs());
        assertEquals("any", result.targetArch());
        assertFalse(result.signatureValid());
        assertEquals(64, result.backendSha256().length());
        assertEquals(64, result.webSha256().length());
        assertEquals(64, result.packageSha256().length());
        assertTrue(result.packageSize() > 0);
    }

    @Test
    void rejectsUnsignedPackageWhenSignatureIsRequired() throws Exception {
        properties.setRequireSignature(true);
        Path packageFile = UpgradePackageFixtures.validPackage(objectMapper, temporaryDirectory, "release-1.1.0");

        assertRejected(packageFile, "Ed25519 发布签名");
    }

    @Test
    void acceptsPackageSignedByConfiguredEd25519Key() throws Exception {
        var keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String encodedKey = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(keyPair.getPublic().getEncoded());
        Path publicKey = temporaryDirectory.resolve("upgrade-public.pem");
        Files.writeString(publicKey, "-----BEGIN PUBLIC KEY-----\n" + encodedKey
                + "\n-----END PUBLIC KEY-----\n", StandardCharsets.US_ASCII);
        properties.setPublicKeyPath(publicKey.toString());
        properties.setRequireSignature(true);
        Path packageFile = UpgradePackageFixtures.signedPackage(
                objectMapper, temporaryDirectory, "release-signed-1.1.0", keyPair.getPrivate());

        VerifiedPackage result = verifier.verify(packageFile);

        assertTrue(result.signatureValid());
        assertEquals("release-signed-1.1.0", result.packageId());
    }

    @Test
    void rejectsPackageWhenAnArtifactHashWasTampered() throws Exception {
        Path packageFile = UpgradePackageFixtures.packageFile(
                objectMapper,
                temporaryDirectory,
                "release-bad-hash",
                Map.of("backendSha256", "0".repeat(64)),
                UpgradePackageFixtures.validWebArchive(),
                Map.of());

        assertRejected(packageFile, "哈希校验失败");
    }

    @Test
    void rejectsUnknownTopLevelEntry() throws Exception {
        Path packageFile = UpgradePackageFixtures.packageFile(
                objectMapper,
                temporaryDirectory,
                "release-extra-file",
                Map.of(),
                UpgradePackageFixtures.validWebArchive(),
                Map.of("README.txt", "unexpected".getBytes(StandardCharsets.UTF_8)));

        assertRejected(packageFile, "未声明文件");
    }

    @Test
    void rejectsZipSlipEntry() throws Exception {
        Path packageFile = UpgradePackageFixtures.packageFile(
                objectMapper,
                temporaryDirectory,
                "release-zip-slip",
                Map.of(),
                UpgradePackageFixtures.validWebArchive(),
                Map.of("../outside.txt", "escape".getBytes(StandardCharsets.UTF_8)));

        assertRejected(packageFile, "非法或重复路径");
    }

    @Test
    void rejectsTraversalInsideWebTarArchive() throws Exception {
        Path packageFile = UpgradePackageFixtures.packageFile(
                objectMapper,
                temporaryDirectory,
                "release-tar-traversal",
                Map.of(),
                UpgradePackageFixtures.traversalWebArchive(),
                Map.of());

        assertRejected(packageFile, "不安全的文件类型或路径");
    }

    @Test
    void rejectsWebArchiveWithoutRootIndex() throws Exception {
        Path packageFile = UpgradePackageFixtures.packageFile(
                objectMapper,
                temporaryDirectory,
                "release-no-index",
                Map.of(),
                UpgradePackageFixtures.webArchiveWithoutIndex(),
                Map.of());

        assertRejected(packageFile, "根目录缺少 index.html");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidManifestFields")
    void rejectsInvalidManifestFields(String scenario, String field, Object invalidValue,
                                      String expectedMessage) throws Exception {
        Map<String, Object> override = new LinkedHashMap<>();
        override.put(field, invalidValue);
        Path packageFile = UpgradePackageFixtures.packageFile(
                objectMapper,
                temporaryDirectory,
                "release-invalid-manifest",
                override,
                UpgradePackageFixtures.validWebArchive(),
                Map.of());

        assertRejected(packageFile, expectedMessage);
    }

    private static Stream<Arguments> invalidManifestFields() {
        return Stream.of(
                Arguments.of("unsupported schemaVersion", "schemaVersion", 2, "清单版本"),
                Arguments.of("unsafe packageId", "packageId", "../release", "packageId 不合法"),
                Arguments.of("non-semantic version", "version", "latest", "版本格式不合法"),
                Arguments.of("prerelease version", "version", "V1.1.0-rc1", "版本格式不合法"),
                Arguments.of("empty compatibleFrom", "compatibleFrom", List.of(), "compatibleFrom 不合法"),
                Arguments.of("malformed compatibleFrom", "compatibleFrom", List.of("latest"), "compatibleFrom 不合法"),
                Arguments.of("malformed web hash", "webSha256", "not-a-sha256", "哈希字段不完整"),
                Arguments.of("string migration flag", "databaseMigration", "true", "databaseMigration 必须为布尔值"),
                Arguments.of("empty signed changes", "changes", List.of(), "必须包含 1 至 500 条"),
                Arguments.of("unsupported target OS", "targetOs", "windows", "目标操作系统或架构不合法"));
    }

    private void assertRejected(Path packageFile, String messageFragment) {
        BusinessException error = assertThrows(BusinessException.class, () -> verifier.verify(packageFile));
        assertEquals(400, error.getCode());
        assertTrue(error.getMessage().contains(messageFragment),
                () -> "Expected error containing '" + messageFragment + "' but got: " + error.getMessage());
    }
}
