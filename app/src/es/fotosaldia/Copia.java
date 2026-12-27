package es.fotosaldia;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Copia de la configuración, cifrada con una contraseña que solo sabe el usuario. */
final class Copia {
    static final String MARCA = "FOTOSALDIA1\n";
    private static final int VUELTAS = 310000;

    private Copia() {
    }

    static String cierra(String texto, char[] clave) throws IOException {
        try {
            byte[] sal = new byte[16], iv = new byte[12];
            SecureRandom r = new SecureRandom();
            r.nextBytes(sal);
            r.nextBytes(iv);
            byte[] c = cifra(Cipher.ENCRYPT_MODE, clave, sal, iv).doFinal(texto.getBytes("UTF-8"));
            byte[] t = Arrays.copyOf(sal, 28 + c.length);
            System.arraycopy(iv, 0, t, 16, 12);
            System.arraycopy(c, 0, t, 28, c.length);
            return MARCA + Base64.getEncoder().encodeToString(t) + "\n";
        } catch (GeneralSecurityException e) {
            throw new IOException("Este móvil no puede cifrar la copia.");
        }
    }

    static String abre(String copia, char[] clave) throws IOException {
        if (!copia.startsWith(MARCA)) throw new IOException("Ese archivo no es una copia de esta app.");
        try {
            byte[] t = Base64.getDecoder().decode(copia.substring(MARCA.length()).trim());
            if (t.length < 44) throw new IOException("La copia está incompleta.");
            Cipher c = cifra(Cipher.DECRYPT_MODE, clave, Arrays.copyOf(t, 16), Arrays.copyOfRange(t, 16, 28));
            return new String(c.doFinal(t, 28, t.length - 28), "UTF-8");
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException("La contraseña no es esa, o el archivo está dañado.");
        }
    }

    private static byte[] llave(char[] clave, byte[] sal) throws GeneralSecurityException {
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new PBEKeySpec(clave, sal, VUELTAS, 256)).getEncoded();
    }

    static byte[] deriva(char[] clave, byte[] sal) throws IOException {
        try {
            return llave(clave, sal);
        } catch (GeneralSecurityException e) {
            throw new IOException("Este móvil no puede comprobar el código.");
        }
    }

    private static Cipher cifra(int modo, char[] clave, byte[] sal, byte[] iv) throws GeneralSecurityException {
        byte[] k = llave(clave, sal);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(modo, new SecretKeySpec(k, "AES"), new GCMParameterSpec(128, iv));
        return c;
    }
}
