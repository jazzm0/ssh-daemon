package com.sshdaemon.util;

import static com.sshdaemon.util.AndroidLogger.getLogger;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.slf4j.Logger;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Base64;
import java.util.function.Supplier;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Keeps the SSH password encrypted at rest. The AES key lives in the Android Keystore
 * (non-exportable, hardware-backed where available); preferences only hold IV and
 * ciphertext. Keystore keys are not part of backups, so a restored ciphertext cannot be
 * decrypted on another device; {@link #load} then returns null and the app generates a
 * new password.
 */
public final class PasswordStore {

    public static final String PREF_KEY = "encrypted_password";

    private static final Logger logger = getLogger();
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "sshdaemon_password";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final String SEPARATOR = ":";

    private final Supplier<SecretKey> keySupplier;

    public PasswordStore() {
        this(PasswordStore::getOrCreateKeystoreKey);
    }

    PasswordStore(Supplier<SecretKey> keySupplier) {
        this.keySupplier = keySupplier;
    }

    /**
     * @return the stored password, or null if none is stored or it cannot be decrypted.
     */
    public String load(SharedPreferences prefs) {
        var stored = prefs.getString(PREF_KEY, null);
        return stored == null ? null : decrypt(stored);
    }

    public void save(SharedPreferences.Editor editor, String password) {
        editor.putString(PREF_KEY, encrypt(password));
    }

    String encrypt(String password) {
        try {
            var cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keySupplier.get());
            var ciphertext = cipher.doFinal(password.getBytes(StandardCharsets.UTF_8));
            var encoder = Base64.getEncoder();
            return encoder.encodeToString(cipher.getIV()) + SEPARATOR + encoder.encodeToString(ciphertext);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to encrypt password", e);
        }
    }

    String decrypt(String stored) {
        var parts = stored.split(SEPARATOR, 2);
        if (parts.length != 2) {
            return null;
        }
        try {
            var decoder = Base64.getDecoder();
            var cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keySupplier.get(),
                    new GCMParameterSpec(GCM_TAG_BITS, decoder.decode(parts[0])));
            return new String(cipher.doFinal(decoder.decode(parts[1])), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException | IllegalStateException e) {
            logger.warn("Stored password cannot be decrypted, a new one is needed", e);
            return null;
        }
    }

    private static SecretKey getOrCreateKeystoreKey() {
        try {
            var keyStore = KeyStore.getInstance(KEYSTORE);
            keyStore.load(null);
            if (keyStore.getKey(KEY_ALIAS, null) instanceof SecretKey key) {
                return key;
            }
            var generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
            generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            return generator.generateKey();
        } catch (GeneralSecurityException | java.io.IOException e) {
            throw new IllegalStateException("Android Keystore unavailable", e);
        }
    }
}
