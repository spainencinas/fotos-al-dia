package es.fotosaldia;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;

/** quickXorHash, la huella que OneDrive guarda de cada archivo. */
final class Hash {
    private final byte[] trozos = new byte[160]; // La posición (11 bits por byte) se repite cada 160 bytes.
    private long largo;

    void suma(byte[] b, int n) {
        int p = (int) (largo % 160);
        for (int i = 0; i < n; i++) {
            trozos[p] ^= b[i];
            if (++p == 160) p = 0;
        }
        largo += n;
    }

    String fin() {
        byte[] h = new byte[20];
        for (int i = 0; i < 160; i++) {
            int bit = (i * 11) % 160, v = trozos[i] & 0xFF;
            h[bit / 8] ^= (byte) (v << (bit % 8));
            if (bit % 8 != 0) h[(bit / 8 + 1) % 20] ^= (byte) (v >> (8 - bit % 8));
        }
        for (int i = 0; i < 8; i++) h[12 + i] ^= (byte) (largo >>> (8 * i));
        return Base64.getEncoder().encodeToString(h);
    }

    static String de(File f) throws IOException {
        Hash h = new Hash();
        byte[] b = new byte[1 << 17];
        try (InputStream e = new FileInputStream(f)) {
            int n;
            while ((n = e.read(b)) > 0) h.suma(b, n);
        }
        return h.fin();
    }
}
