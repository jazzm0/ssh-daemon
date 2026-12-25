package com.sshdaemon.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.SharedPreferences;

import org.junit.jupiter.api.Test;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

class PasswordStoreTest {

    private static SecretKey newKey() throws Exception {
        var generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        return generator.generateKey();
    }

    @Test
    void roundTripReturnsOriginalPassword() throws Exception {
        var key = newKey();
        var store = new PasswordStore(() -> key);

        assertEquals("s3cr3t-pässword", store.decrypt(store.encrypt("s3cr3t-pässword")));
    }

    @Test
    void storedValueIsNotPlainTextAndUsesFreshIv() throws Exception {
        var key = newKey();
        var store = new PasswordStore(() -> key);

        var first = store.encrypt("password");
        var second = store.encrypt("password");

        assertNotEquals(first, second);
        assertEquals(-1, first.indexOf("password"));
    }

    @Test
    void differentKeyCannotDecrypt() throws Exception {
        var encrypted = new PasswordStore(PasswordStoreTest::uncheckedKey).encrypt("password");

        assertNull(new PasswordStore(PasswordStoreTest::uncheckedKey).decrypt(encrypted));
    }

    @Test
    void malformedValueReturnsNull() throws Exception {
        var key = newKey();
        var store = new PasswordStore(() -> key);

        assertNull(store.decrypt("not-a-valid-value"));
        assertNull(store.decrypt("%%%:%%%"));
    }

    @Test
    void loadReturnsNullWhenNothingStored() throws Exception {
        var key = newKey();
        var prefs = mock(SharedPreferences.class);
        when(prefs.getString(PasswordStore.PREF_KEY, null)).thenReturn(null);

        assertNull(new PasswordStore(() -> key).load(prefs));
    }

    @Test
    void loadDecryptsStoredValue() throws Exception {
        var key = newKey();
        var store = new PasswordStore(() -> key);
        var prefs = mock(SharedPreferences.class);
        when(prefs.getString(PasswordStore.PREF_KEY, null)).thenReturn(store.encrypt("password"));

        assertEquals("password", store.load(prefs));
    }

    private static SecretKey uncheckedKey() {
        try {
            return newKey();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
