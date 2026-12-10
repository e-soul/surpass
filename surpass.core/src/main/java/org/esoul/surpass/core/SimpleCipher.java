/*
   Copyright 2017-2026 e-soul.org
   All rights reserved.

   Redistribution and use in source and binary forms, with or without modification, are permitted
   provided that the following conditions are met:

   1. Redistributions of source code must retain the above copyright notice, this list of conditions
      and the following disclaimer.
   2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions
      and the following disclaimer in the documentation and/or other materials provided with the distribution.

   THIS SOFTWARE IS PROVIDED BY THE AUTHOR AND CONTRIBUTORS ``AS IS'' AND ANY EXPRESS OR IMPLIED
   WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS
   FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE AUTHOR OR CONTRIBUTORS BE LIABLE
   FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING,
   BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR
   BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT
   LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
   SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
*/
package org.esoul.surpass.core;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.PBEParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.esoul.surpass.crypto.api.CipherInputFormatException;
import org.esoul.surpass.crypto.api.CryptoService;

/**
 * Password-based encryption. Data is written in format version 1:
 *
 * <pre>
 * [version - 1 byte][iteration count - 4 bytes][salt - 16 bytes][nonce - 12 bytes][payload length - 8 bytes][cipher text][tag - 16 bytes]
 * </pre>
 *
 * The key is derived from the password with PBKDF2-HMAC-SHA-512 and the payload is encrypted with AES-256-GCM. Everything before the cipher text is the
 * header. It is not encrypted but it is authenticated together with the cipher text. Integers are big-endian. The version is always the first byte and it
 * determines the rest of the layout.
 * <p>
 * Format version 0 can still be decrypted. It has no integrity check, so decrypting it with a wrong key is not always detected.
 *
 * @author mgp
 */
public class SimpleCipher implements CryptoService {

    private static final byte VERSION_LEGACY = 0;

    private static final byte VERSION_1 = 1;

    private static final String KDF_ALGO = "PBKDF2WithHmacSHA512";

    private static final String CIPHER_ALGO = "AES/GCM/NoPadding";

    private static final String KEY_ALGO = "AES";

    private static final int KEY_BITS = 256;

    private static final String LEGACY_PBE_ALGO = System.getProperty(ConfigurationProperties.PBE_ALGO, "PBEWithHmacSHA512AndAES_128");

    private static final int LEGACY_ITERATION_COUNT = Integer.getInteger(ConfigurationProperties.ITERATION_COUNT, 100);

    private static final int LEGACY_SALT_LEN = Integer.getInteger(ConfigurationProperties.SALT_LEN, 16);

    private static final int LEGACY_IV_LEN = Integer.getInteger(ConfigurationProperties.IV_LEN, 16);

    private static final String DIGEST_ALGO = System.getProperty(ConfigurationProperties.DIGEST_ALGO, "SHA-512");

    private static final String DAMAGED_MESSAGE = "The data is damaged or incomplete.";

    public static final int VERSION_LEN = 1;

    public static final int SALT_LEN = 16;

    public static final int NONCE_LEN = 12;

    public static final int HEADER_LEN = VERSION_LEN + Integer.BYTES + SALT_LEN + NONCE_LEN + Long.BYTES;

    public static final int TAG_LEN = 16;

    /** The iteration count used for encryption. */
    public static final int ITERATION_COUNT = 600_000;

    /** The lowest iteration count accepted for decryption. */
    public static final int MIN_ITERATION_COUNT = 220_000;

    /** The highest iteration count accepted for decryption. Keeps damaged or hostile data from stalling the application. */
    public static final int MAX_ITERATION_COUNT = 10_000_000;

    private SecureRandom secureRandom = new SecureRandom();

    @Override
    public byte[] encrypt(char[] key, byte[] data) throws GeneralSecurityException {
        byte[] salt = new byte[SALT_LEN];
        secureRandom.nextBytes(salt);

        byte[] nonce = new byte[NONCE_LEN];
        secureRandom.nextBytes(nonce);

        ByteBuffer output = ByteBuffer.allocate(HEADER_LEN + data.length + TAG_LEN);
        output.put(VERSION_1).putInt(ITERATION_COUNT).put(salt).put(nonce).putLong(data.length);

        Cipher cipher = createCipher(Cipher.ENCRYPT_MODE, key, salt, nonce, ITERATION_COUNT);
        cipher.updateAAD(output.array(), 0, HEADER_LEN);
        cipher.doFinal(data, 0, data.length, output.array(), HEADER_LEN);
        return output.array();
    }

    @Override
    public byte[] decrypt(char[] key, byte[] cipherInput) throws GeneralSecurityException {
        if (cipherInput.length < VERSION_LEN) {
            throw new CipherInputFormatException(DAMAGED_MESSAGE);
        }
        return switch (cipherInput[0]) {
        case VERSION_LEGACY -> decryptLegacy(key, cipherInput);
        case VERSION_1 -> decryptVersion1(key, cipherInput);
        default -> throw new CipherInputFormatException(
                "Unsupported format version " + Byte.toUnsignedInt(cipherInput[0]) + ". The data may have been written by a newer version of Surpass.");
        };
    }

    private byte[] decryptVersion1(char[] key, byte[] cipherInput) throws GeneralSecurityException {
        if (cipherInput.length < HEADER_LEN + TAG_LEN) {
            throw new CipherInputFormatException(DAMAGED_MESSAGE);
        }
        ByteBuffer header = ByteBuffer.wrap(cipherInput, VERSION_LEN, HEADER_LEN - VERSION_LEN);
        int iterationCount = header.getInt();
        if (iterationCount < MIN_ITERATION_COUNT || iterationCount > MAX_ITERATION_COUNT) {
            throw new CipherInputFormatException("Unsupported iteration count " + iterationCount + ".");
        }
        byte[] salt = new byte[SALT_LEN];
        header.get(salt);
        byte[] nonce = new byte[NONCE_LEN];
        header.get(nonce);
        long payloadLen = header.getLong();
        long actualPayloadLen = cipherInput.length - HEADER_LEN - TAG_LEN;
        if (payloadLen != actualPayloadLen) {
            throw new CipherInputFormatException(DAMAGED_MESSAGE + " Expected " + payloadLen + " bytes, found " + actualPayloadLen + ".");
        }

        Cipher cipher = createCipher(Cipher.DECRYPT_MODE, key, salt, nonce, iterationCount);
        cipher.updateAAD(cipherInput, 0, HEADER_LEN);
        try {
            return cipher.doFinal(cipherInput, HEADER_LEN, cipherInput.length - HEADER_LEN);
        } catch (AEADBadTagException e) {
            throw (AEADBadTagException) new AEADBadTagException("Wrong password, or the data has been modified.").initCause(e);
        }
    }

    private Cipher createCipher(int mode, char[] key, byte[] salt, byte[] nonce, int iterationCount) throws GeneralSecurityException {
        PBEKeySpec keySpec = new PBEKeySpec(key, salt, iterationCount, KEY_BITS);
        byte[] keyBytes = null;
        try {
            keyBytes = SecretKeyFactory.getInstance(KDF_ALGO).generateSecret(keySpec).getEncoded();
            Cipher cipher = Cipher.getInstance(CIPHER_ALGO);
            cipher.init(mode, new SecretKeySpec(keyBytes, KEY_ALGO), new GCMParameterSpec(TAG_LEN * Byte.SIZE, nonce));
            return cipher;
        } finally {
            keySpec.clearPassword();
            if (null != keyBytes) {
                Arrays.fill(keyBytes, (byte) 0);
            }
        }
    }

    private byte[] decryptLegacy(char[] key, byte[] cipherInput) throws GeneralSecurityException {
        int headerLen = VERSION_LEN + LEGACY_SALT_LEN + LEGACY_IV_LEN;
        if (cipherInput.length <= headerLen) {
            throw new CipherInputFormatException(DAMAGED_MESSAGE);
        }
        byte[] salt = Arrays.copyOfRange(cipherInput, VERSION_LEN, VERSION_LEN + LEGACY_SALT_LEN);
        byte[] iv = Arrays.copyOfRange(cipherInput, VERSION_LEN + LEGACY_SALT_LEN, headerLen);

        SecretKey secretKey = SecretKeyFactory.getInstance(LEGACY_PBE_ALGO).generateSecret(new PBEKeySpec(key));
        Cipher cipher = Cipher.getInstance(LEGACY_PBE_ALGO);
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new PBEParameterSpec(salt, LEGACY_ITERATION_COUNT, new IvParameterSpec(iv)));
        return cipher.doFinal(cipherInput, headerLen, cipherInput.length - headerLen);
    }

    @Override
    public char[] digest(char[] input) throws GeneralSecurityException {
        MessageDigest messageDigest = MessageDigest.getInstance(DIGEST_ALGO);
        ByteBuffer inputByteBuffer = StandardCharsets.UTF_8.encode(CharBuffer.wrap(input));
        byte[] digest = messageDigest.digest(inputByteBuffer.array());
        char[] hexDigits = "0123456789abcdef".toCharArray();
        char[] hexValue = new char[digest.length * 2];
        for (int i = 0; i < digest.length; i++) {
            int v = Byte.toUnsignedInt(digest[i]);
            hexValue[i * 2] = hexDigits[v >>> 4];
            hexValue[i * 2 + 1] = hexDigits[v & 0xf];
        }
        return hexValue;
    }
}
