package es.fotosaldia;

import java.io.IOException;

/** Error con un texto que se puede enseñar. Si es grave, se para toda la sincronización. */
final class Fallo extends IOException {
    final int codigo;
    final boolean grave;

    Fallo(int codigo, boolean grave, String texto) {
        super(texto);
        this.codigo = codigo;
        this.grave = grave;
    }
}
