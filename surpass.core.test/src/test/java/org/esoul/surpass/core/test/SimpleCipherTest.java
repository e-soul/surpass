package org.esoul.surpass.core.test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

import javax.crypto.AEADBadTagException;
import javax.crypto.BadPaddingException;

import org.esoul.surpass.core.SimpleCipher;
import org.esoul.surpass.crypto.api.CipherInputFormatException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class SimpleCipherTest {

    private static final byte[] CLEAR_TEXT = "AAAA".getBytes(StandardCharsets.UTF_8);

    private static final char[] KEY = "123".toCharArray();

    private static final int EXPECTED_CIPHER_TEXT_LEN = SimpleCipher.HEADER_LEN + CLEAR_TEXT.length + SimpleCipher.TAG_LEN;

    /** Written by the cipher as it was before format version 1. Key "legacy-key", clear text "Surpass legacy". */
    private static final byte[] LEGACY_CIPHER_TEXT = HexFormat.of()
            .parseHex("002496cb254690c4f8423fe0a6e254bbb50a03496b01fc7bfa8b50d9c7e8d2583e4506e059748e50ff1fbd437e8d5c7b42");

    /**
     * Written by an independent implementation of format version 1. Key "version-1-key", clear text "Surpass version 1", 250,000 iterations, salt 00..0f, nonce
     * a0..ab.
     */
    private static final byte[] VERSION_1_CIPHER_TEXT = HexFormat.of().parseHex("010003d090000102030405060708090a0b0c0d0e0fa0a1a2a3a4a5a6a7a8a9aaab"
            + "00000000000000117b3b6309293a0727a8e3b82393a05f793400bd64718dd272decda01070266db130");

    private static final int ITERATION_COUNT_INDEX = 1;

    private static final int PAYLOAD_LEN_LAST_INDEX = SimpleCipher.HEADER_LEN - 1;

    private SimpleCipher cipher = new SimpleCipher();

    @Test
    public void testEncrypt() throws Exception {
        byte[] cipherText = cipher.encrypt(KEY, CLEAR_TEXT);
        Assertions.assertEquals(EXPECTED_CIPHER_TEXT_LEN, cipherText.length, "Unexpected cipher text length!");
        Assertions.assertEquals(1, cipherText[0], "Unexpected format version!");
    }

    @Test
    public void testDecrypt() throws Exception {
        byte[] data = cipher.decrypt(KEY, cipher.encrypt(KEY, CLEAR_TEXT));
        Assertions.assertTrue(Arrays.equals(CLEAR_TEXT, data), "Incorrect decryption!");
    }

    @Test
    public void testDecryptNegative() throws Exception {
        Assertions.assertThrows(BadPaddingException.class, () -> cipher.decrypt("103".toCharArray(), cipher.encrypt(KEY, CLEAR_TEXT)));
    }

    @Test
    public void testDecryptLegacy() throws Exception {
        byte[] data = cipher.decrypt("legacy-key".toCharArray(), LEGACY_CIPHER_TEXT);
        Assertions.assertArrayEquals("Surpass legacy".getBytes(StandardCharsets.UTF_8), data);
    }

    @Test
    public void testDecryptVersion1() throws Exception {
        byte[] data = cipher.decrypt("version-1-key".toCharArray(), VERSION_1_CIPHER_TEXT);
        Assertions.assertArrayEquals("Surpass version 1".getBytes(StandardCharsets.UTF_8), data);
    }

    /**
     * One byte in each of: iteration count, salt, nonce, cipher text, tag.
     */
    @ParameterizedTest
    @ValueSource(ints = { 4, 5, 21, 41, 73 })
    public void testDecryptModified(int index) {
        byte[] modified = VERSION_1_CIPHER_TEXT.clone();
        modified[index] ^= 1;
        Assertions.assertThrows(AEADBadTagException.class, () -> cipher.decrypt("version-1-key".toCharArray(), modified));
    }

    @Test
    public void testDecryptWrongSize() {
        byte[] truncated = Arrays.copyOf(VERSION_1_CIPHER_TEXT, VERSION_1_CIPHER_TEXT.length - 1);
        byte[] extended = Arrays.copyOf(VERSION_1_CIPHER_TEXT, VERSION_1_CIPHER_TEXT.length + 1);
        byte[] wrongPayloadLen = VERSION_1_CIPHER_TEXT.clone();
        wrongPayloadLen[PAYLOAD_LEN_LAST_INDEX] ^= 1;
        for (byte[] cipherInput : new byte[][] { truncated, extended, wrongPayloadLen }) {
            Assertions.assertThrows(CipherInputFormatException.class, () -> cipher.decrypt("version-1-key".toCharArray(), cipherInput));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { -1, SimpleCipher.MIN_ITERATION_COUNT - 1, SimpleCipher.MAX_ITERATION_COUNT + 1, Integer.MAX_VALUE })
    public void testDecryptUnsupportedIterationCount(int iterationCount) {
        byte[] modified = VERSION_1_CIPHER_TEXT.clone();
        ByteBuffer.wrap(modified).putInt(ITERATION_COUNT_INDEX, iterationCount);
        Assertions.assertThrows(CipherInputFormatException.class, () -> cipher.decrypt("version-1-key".toCharArray(), modified));
    }

    @Test
    public void testDecryptUnsupportedVersion() {
        byte[] modified = VERSION_1_CIPHER_TEXT.clone();
        modified[0] = 2;
        Assertions.assertThrows(CipherInputFormatException.class, () -> cipher.decrypt("version-1-key".toCharArray(), modified));
    }

    @Test
    public void testDigest() throws Exception {
        char[] digest = cipher.digest("AAAA".toCharArray());
        Assertions.assertEquals(
                "53b74be8b295b733fdfafbd7d2a22b1686733740de7fdc592b26cf3e1874cfce158170ce9230e24696331a61829244e5d9f48abdacc9ffa8c4cb498724844cf8",
                new String(digest));
    }
}
