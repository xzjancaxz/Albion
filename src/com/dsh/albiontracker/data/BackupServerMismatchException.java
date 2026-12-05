package com.dsh.albiontracker.data;

import org.json.JSONException;

/**
 * La copia de seguridad declara un servidor distinto del activo.
 *
 * <p>Se lanza <b>antes</b> de abrir la transacción de importación, así que no
 * se ha tocado ninguna fila cuando la interfaz pide confirmación. La decisión
 * de mezclar o no es explícita: el usuario ve de qué servidor viene la copia y
 * en cuál se va a importar.</p>
 */
public final class BackupServerMismatchException extends JSONException {

    /** Identificador de serialización de la excepción (JSONException es serializable). */
    private static final long serialVersionUID = 1L;

    /** Servidor que declara el respaldo (p. ej. {@code east}). */
    public final String backupServer;
    /** Servidor activo en ese momento (p. ej. {@code west}). */
    public final String currentServer;

    public BackupServerMismatchException(String backupServer, String currentServer) {
        super("la copia es del servidor " + backupServer
                + " y el servidor activo es " + currentServer);
        this.backupServer = backupServer;
        this.currentServer = currentServer;
    }
}
