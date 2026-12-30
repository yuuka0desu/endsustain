package com.endsustain.entity.boss;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/** One process, one pair of keys. Only the ledger I/O thread exchanges records. */
final class FinaleLedgerPipe {
    private static final String KEY_ENV = "ENDSUSTAIN_LEDGER_KEYS";
    private static final int REQUEST = 0x45530201, REPLY = 0x45530202;
    private static final int MAX_PAYLOAD = 65536, TAG_BYTES = 16;
    private final SecretKeySpec requestKey, replyKey;
    private final Cipher cipher;
    private final DataInputStream in;
    private final OutputStream out;
    final Process process;
    private long lastSequence;

    FinaleLedgerPipe(ProcessBuilder builder) throws IOException {
        var environment = builder.environment();
        byte[] keys = new byte[64];
        try {
            new SecureRandom().nextBytes(keys);
            requestKey = new SecretKeySpec(keys, 0, 32, "AES");
            replyKey = new SecretKeySpec(keys, 32, 32, "AES");
            cipher = Cipher.getInstance("AES/GCM/NoPadding");
            environment.put(KEY_ENV, Base64.getEncoder().encodeToString(keys));
            process = builder.start();
        } catch (GeneralSecurityException e) {
            throw new IOException("Ledger encryption unavailable", e);
        } finally {
            Arrays.fill(keys, (byte) 0);
            environment.remove(KEY_ENV);
        }
        in = new DataInputStream(process.getInputStream());
        out = process.getOutputStream();
    }

    // Big-endian AAD: 'ES', version, direction, sequence, plaintext length.
    // The first 12 bytes are the nonce. Consume the sequence before any I/O.
    DataInputStream exchange(long sequence, byte[] request) throws IOException {
        if (sequence != lastSequence + 1 || sequence > 0xffff_ffffL
                || request.length == 0 || request.length > MAX_PAYLOAD)
            throw new IOException("Invalid ledger request frame");
        lastSequence = sequence;
        byte[] header = ByteBuffer.allocate(16).putInt(REQUEST).putLong(sequence).putInt(request.length).array();
        try {
            byte[] sealed = crypt(Cipher.ENCRYPT_MODE, requestKey, header, request);
            out.write(header);
            out.write(sealed);
            out.flush();

            in.readFully(header);
            var fields = ByteBuffer.wrap(header);
            if (fields.getInt() != REPLY || fields.getLong() != sequence)
                throw new IOException("Invalid ledger reply header");
            int length = fields.getInt();
            if (length <= 0 || length > MAX_PAYLOAD) throw new IOException("Invalid ledger reply length");
            byte[] reply = new byte[length + TAG_BYTES];
            in.readFully(reply);
            byte[] verified = crypt(Cipher.DECRYPT_MODE, replyKey, header, reply);
            return new DataInputStream(new ByteArrayInputStream(verified));
        } catch (GeneralSecurityException e) {
            throw new IOException("Ledger encryption or authentication failed", e);
        }
    }

    private byte[] crypt(int mode, SecretKeySpec key, byte[] header, byte[] data) throws GeneralSecurityException {
        cipher.init(mode, key, new GCMParameterSpec(TAG_BYTES * 8, header, 0, 12));
        cipher.updateAAD(header);
        return cipher.doFinal(data);
    }
}
