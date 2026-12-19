package com.flowforge.security;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SecretEncryption {
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    public SecretEncryption(@Value("${APP_ENCRYPTION_KEY}") String configuredKey) {
        var bytes = Base64.getDecoder().decode(configuredKey);
        if (bytes.length != 32) throw new IllegalArgumentException("APP_ENCRYPTION_KEY must contain 32 Base64-encoded bytes");
        key = new SecretKeySpec(bytes, "AES");
    }

    public byte[] encrypt(byte[] value, byte[] context) {
        var nonce = new byte[12];
        random.nextBytes(nonce);
        try {
            var cipher = cipher(Cipher.ENCRYPT_MODE, nonce, context);
            return ByteBuffer.allocate(nonce.length + cipher.getOutputSize(value.length))
                    .put(nonce).put(cipher.doFinal(value)).array();
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Security data could not be encrypted", error);
        }
    }

    public byte[] decrypt(byte[] value, byte[] context) {
        var buffer = ByteBuffer.wrap(value);
        var nonce = new byte[12];
        buffer.get(nonce);
        var encrypted = new byte[buffer.remaining()];
        buffer.get(encrypted);
        try {
            return cipher(Cipher.DECRYPT_MODE, nonce, context).doFinal(encrypted);
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Security data could not be decrypted", error);
        }
    }

    private Cipher cipher(int mode, byte[] nonce, byte[] context) throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(context);
        return cipher;
    }
}
