package com.cloudvault.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class EncryptionServiceTest {

    private final EncryptionService encryptionService = new EncryptionService();

    @Test
    void encryptAndDecryptRoundTripPreservesPlaintextWithUniqueIv() throws Exception {
        String key = encryptionService.generateKey();
        byte[] plaintext = "CloudVault AES-256-GCM test payload".getBytes(StandardCharsets.UTF_8);

        byte[] encrypted1 = encryptionService.encrypt(plaintext, key);
        byte[] encrypted2 = encryptionService.encrypt(plaintext, key);

        assertNotEquals(
                java.util.Base64.getEncoder().encodeToString(encrypted1),
                java.util.Base64.getEncoder().encodeToString(encrypted2),
                "Each encryption call must use a fresh random IV"
        );

        byte[] decrypted = encryptionService.decrypt(encrypted1, key);
        assertArrayEquals(plaintext, decrypted);
    }

    @Test
    void decryptWithWrongKeyFails() throws Exception {
        String key1 = encryptionService.generateKey();
        String key2 = encryptionService.generateKey();
        byte[] encrypted = encryptionService.encrypt("secret".getBytes(StandardCharsets.UTF_8), key1);

        assertThrows(Exception.class, () -> encryptionService.decrypt(encrypted, key2));
    }

    @Test
    void decryptCorruptedCiphertextOrTagThrowsAeadException() throws Exception {
        String key = encryptionService.generateKey();
        byte[] encrypted = encryptionService.encrypt("integrity-protected".getBytes(StandardCharsets.UTF_8), key);
        encrypted[encrypted.length - 1] ^= 0x01; // flip last bit of GCM auth tag

        assertThrows(javax.crypto.AEADBadTagException.class, () -> encryptionService.decrypt(encrypted, key));
    }
}
