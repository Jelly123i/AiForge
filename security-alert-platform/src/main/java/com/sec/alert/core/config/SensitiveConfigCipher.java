package com.sec.alert.core.config;

import org.jasypt.encryption.pbe.PooledPBEStringEncryptor;
import org.jasypt.encryption.pbe.config.SimpleStringPBEConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class SensitiveConfigCipher {
    private final PooledPBEStringEncryptor encryptor;

    public SensitiveConfigCipher(@Value("${security.config-encryption-password}") String password) {
        SimpleStringPBEConfig config = new SimpleStringPBEConfig();
        config.setPassword(password);
        config.setAlgorithm("PBEWITHHMACSHA512ANDAES_256");
        config.setKeyObtentionIterations("1000");
        config.setPoolSize("1");
        config.setProviderName("SunJCE");
        config.setSaltGeneratorClassName("org.jasypt.salt.RandomSaltGenerator");
        config.setIvGeneratorClassName("org.jasypt.iv.RandomIvGenerator");
        config.setStringOutputType("base64");
        encryptor = new PooledPBEStringEncryptor();
        encryptor.setConfig(config);
    }

    public String encrypt(String value) {
        if (!StringUtils.hasText(value) || value.startsWith("ENC(")) return value;
        return "ENC(" + encryptor.encrypt(value) + ")";
    }

    public String decrypt(String value) {
        if (!StringUtils.hasText(value) || !value.startsWith("ENC(") || !value.endsWith(")")) return value;
        return encryptor.decrypt(value.substring(4, value.length() - 1));
    }
}
