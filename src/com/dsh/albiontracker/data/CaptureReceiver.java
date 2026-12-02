package com.dsh.albiontracker.data;

import com.dsh.albiontracker.AppLog;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Recibe el volcado PCAP que PCAPdroid manda y lo guarda en disco.
 *
 * <p>Se usa el exportador <b>TCP</b> de PCAPdroid («pcap-over-ip»): la propia
 * documentación de PCAPdroid advierte que el exportador UDP puede perder y
 * reordenar paquetes (captura parcial), y recomienda TCP para análisis en
 * tiempo real. Con UDP se perdían justo los mensajes pequeños en ráfaga (los
 * avisos de combate, la plata, la fama), mientras el movimiento continuo
 * llegaba: por eso la actividad salía vacía. El stream TCP entrega los bytes
 * en orden y sin huecos.</p>
 *
 * <p>El fichero es un <b>pcap de verdad</b> (enlace «raw IP», el que entiende
 * Wireshark): se escribe tal cual llega el stream de PCAPdroid, que ya incluye
 * la cabecera global y los registros.</p>
 *
 * <p>Cada sesión usa SU servidor: el hilo de recepción cierra el suyo y no
 * toca el de una sesión nueva (la generación lo identifica). Por eso
 * {@link #stop()} ya no espera (ni bloquea el hilo que llama) a que el hilo
 * viejo termine.</p>
 */
public final class CaptureReceiver {

    /**
     * Extremos del rango de puertos efímeros de Linux.
     *
     * <p>Van ANTES de {@link #PORT} a propósito: las constantes estáticas se
     * inicializan en orden textual y {@code choosePort()} las lee.</p>
     */
    private static final int PORT_MIN = 49152;
    private static final int PORT_MAX = 65535;

    /**
     * Puerto de escucha, elegido al azar dentro del rango efímero al cargar
     * esta clase.
     *
     * <p>Antes era el fijo 5123: cualquier app del móvil sabía a qué puerto
     * loopback conectarse para inyectar un pcap falso. Ahora es un puerto
     * impredecible por proceso. Se elige en la inicialización (y no con
     * {@code bind(0)}) porque {@code CaptureControl} anuncia este valor a
     * PCAPdroid en el intent de control <b>antes</b> de que el receptor
     * arranque: el valor debe conocerse ya entonces. El puerto real que queda
     * ligado se revalida con {@link java.net.ServerSocket#getLocalPort()} en
     * {@link #start(Context)}, en {@link #peerUid(Socket, int)} y en el
     * registro.</p>
     */
    public static final int PORT = choosePort();

    /** Espera máxima al hilo receptor anterior antes de resetear el flujo. */
    private static final long PREVIOUS_JOIN_MS = 1500L;

    /**
     * Tope del volcado en disco (64 MB). Al llegar se deja de escribir y se
     * avisa en el registro: antes crecía sin límite y podía llenar el
     * almacenamiento del móvil.
     */
    private static final long MAX_PCAP_BYTES = 64L * 1024L * 1024L;

    /**
     * Tope de bytes que se aceptan en toda la captura (4× el volcado en disco).
     *
     * <p>El tope de disco solo deja de escribir; el flujo se seguía leyendo y
     * parseando sin límite. Un cliente local que inyectara datos (o un
     * PCAPdroid descontrolado) podía mantener el hilo ocupado para siempre.
     * Al superarlo se cierra la conexión, se deja de aceptar y se para el
     * receptor.</p>
     */
    private static final long MAX_SESSION_BYTES = 4L * MAX_PCAP_BYTES;

    /** Bytes mínimos para validar la cabecera global (24) de un pcap. */
    private static final int HEADER_BYTES = 24;

    /** Espera máxima para recibir el arranque del flujo antes de cerrar. */
    private static final int HEADER_TIMEOUT_MS = 15000;

    /**
     * UID de PCAPdroid, o -1 si no se pudo resolver.
     *
     * <p>Se usa para comparar, por {@code /proc/net/tcp}, el UID de quien se
     * conecta con el de PCAPdroid. Es la comprobación más fuerte posible desde
     * Java: {@code SO_PEERCRED} solo existe para sockets UNIX, no para TCP, y
     * Android no expone credenciales del par en {@code Socket}. Si el UID del
     * cliente no se puede resolver (Android puede ocultar {@code /proc/net/tcp},
     * p. ej. desde Android 10), el flujo se ACEPTA y se valida después por su
     * cabecera PCAP: es una mitigación débil, porque la cabecera puede
     * falsificarse, y una decisión de producto; con el rechazo estricto la
     * captura no arrancaba en esos dispositivos (ver CHANGELOG 9.3.0). Un UID
     * resuelto distinto del de PCAPdroid SÍ se rechaza.</p>
     */
    private static volatile int collectorUid = -1;

    /** Datagramas descartados en esta captura (paquete corrupto o disco lleno). */
    private static volatile int discarded;

    /** {@code true} cuando el volcado ya alcanzó {@link #MAX_PCAP_BYTES}. */
    private static volatile boolean pcapFull;

    private static volatile boolean running;
    private static volatile long bytes;
    /**
     * Generación de la captura activa. Volátil porque {@link #decode} la lee
     * por bloque para descartar los datos de un hilo receptor ya sustituido.
     */
    private static volatile long generation;
    private static volatile ServerSocket socket;
    private static volatile Socket client;
    private static File current;
    private static Thread receiverThread;

    /**
     * Serializa {@link #start(Context)} y {@link #stop()}.
     *
     * <p>Antes {@code start} era un {@code synchronized} estático y {@code stop}
     * no tomaba nada: podía leer el socket viejo, anularlo y cerrarlo cuando
     * {@code start} ya había creado el nuevo, dejando {@code running=true} sin
     * servidor. Ahora las dos puertas y las escrituras de estado usan este
     * mismo lock.</p>
     */
    private static final Object LOCK = new Object();

    /**
     * Aviso al servicio de que el receptor se detuvo por su cuenta.
     *
     * <p>Sin esto, cuando el flujo superaba el tope, daba error o el socket
     * moría, el hilo terminaba y el servicio seguía en primer plano anunciando
     * «Captura de datos activa» sin receptor.</p>
     */
    public interface StopListener {
        /**
         * @param session generación de la captura que acaba de pararse
         */
        void onReceiverStopped(long session);
    }

    /** Servicio al que avisar; {@code null} mientras no haya ninguno. */
    private static volatile StopListener stopListener;

    private static final com.dsh.albiontracker.data.photon.PcapStream STREAM =
            new com.dsh.albiontracker.data.photon.PcapStream();

    private CaptureReceiver() {
    }

    /**
     * Arranca el receptor y abre el puerto de escucha.
     *
     * <p>El {@link ServerSocket} se liga a 127.0.0.1 <b>aquí</b>, antes de
     * marcar {@code running}: si el puerto está ocupado el fallo se devuelve al
     * llamador y no queda una captura marcada como activa para siempre. Antes
     * el {@code bind()} corría dentro del hilo y, al fallar, el {@code finally}
     * no reseteaba {@code running} porque {@code socket} seguía siendo
     * {@code null}: {@code start()} ya no hacía nada en los siguientes
     * intentos.</p>
     *
     * @return {@code true} si quedó escuchando; {@code false} si no se pudo
     */
    public static boolean start(Context context) {
        if (context == null) {
            AppLog.log("Pcap", "no se puede arrancar el receptor sin contexto");
            return false;
        }
        // Si la captura ya está en marcha no hay nada que esperar ni resetear.
        synchronized (LOCK) {
            if (running) {
                return true;
            }
        }
        // BAJO-02: esperar (de forma acotada) al hilo receptor anterior ANTES
        // de resetear el flujo. Ese hilo puede estar decodificando un bloque ya
        // leído y, sin esta espera, sus datos acababan contados en la captura
        // nueva. Se hace FUERA de LOCK porque el hilo viejo toma ese mismo lock
        // al limpiar su estado: esperarlo con el lock tomado sería un
        // interbloqueo hasta agotar el tiempo.
        Thread previous;
        synchronized (LOCK) {
            previous = receiverThread;
        }
        if (previous != null && previous != Thread.currentThread()) {
            try {
                previous.join(PREVIOUS_JOIN_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            if (previous.isAlive()) {
                AppLog.log("Pcap", "el receptor anterior no terminó en "
                        + PREVIOUS_JOIN_MS + " ms: se descarta su generación");
            }
        }
        synchronized (LOCK) {
            if (running) {
                return true;
            }
            ServerSocket server = null;
            try {
                // Solo loopback IPv4: PCAPdroid se conecta a 127.0.0.1 (ver
                // CaptureControl). Ojo con InetAddress.getLoopbackAddress():
                // en Android devuelve SIEMPRE ::1 (libcore lo documenta), y
                // un socket ligado a ::1 no recibe las conexiones IPv4 de
                // 127.0.0.1: la captura se quedaba a cero sin ningún error.
                // Ligado a 0.0.0.0 el puerto quedaba abierto a cualquier app
                // del móvil y a toda la Wi-Fi, que podía inyectar datos.
                server = new ServerSocket();
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(
                        InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), PORT));
                // Puerto REALMENTE ligado: puede no ser PORT si el sistema lo
                // reasigna; es el que deben usar la validación de UID y el log.
                int boundPort = server.getLocalPort();
                // Estado limpio: cabecera, tipo de enlace, contadores y actividad.
                bytes = 0L;
                discarded = 0;
                pcapFull = false;
                collectorUid = resolveCollectorUid(context);
                // La generación sube ANTES del reset: si el join de arriba
                // agotó su tiempo, el hilo viejo ya no puede colar un bloque
                // suyo entre el reset y el incremento (decode compara contra
                // esta generación).
                final long mine = ++generation;
                STREAM.reset();
                // La carpeta, la poda y el archivado del volcado anterior se
                // preparan en el hilo del receptor (ver prepareCapture): antes
                // corrían en el hilo que llama a start(), que es el principal
                // desde onStartCommand, con mkdirs/renameTo/listFiles en la UI.
                final File dir = new File(context.getFilesDir(), "captures");
                current = new File(dir, "captura.pcap");
                final ServerSocket bound = server;
                final File target = current;
                final int port = boundPort;
                socket = server;
                running = true;
                Thread thread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        receive(bound, target, mine, port);
                    }
                }, "pcap-receiver");
                receiverThread = thread;
                thread.start();
                AppLog.log("Pcap",
                        "escuchando TCP " + port + " (loopback) para el volcado"
                                + " de PCAPdroid");
                return true;
            } catch (Exception error) {
                // Limpieza incondicional: un fallo del bind (o de las carpetas
                // o del fichero) deja la captura parada de verdad, sin esperar
                // a que un finally compare socket==server.
                running = false;
                socket = null;
                receiverThread = null;
                if (server != null) {
                    try {
                        server.close();
                    } catch (Exception closeError) {
                        AppLog.failure("CaptureReceiver", "CaptureReceiver#start", closeError);
                        // ya cerrado
                    }
                }
                AppLog.log("Pcap",
                        "no se pudo abrir el receptor TCP en 127.0.0.1:" + PORT
                                + ": " + error);
                AppLog.failure("CaptureReceiver", "CaptureReceiver#start", error);
                return false;
            }
        }
    }

    /**
     * Puerto efímero aleatorio para este proceso (ver {@link #PORT}).
     *
     * <p>No se usa {@code bind(0)} porque el puerto hay que anunciarlo a
     * PCAPdroid en el intent de control antes de abrir el socket; el rango es
     * el de puertos efímeros de Linux, así que no pisa servicios conocidos.</p>
     */
    private static int choosePort() {
        java.util.Random random = new java.util.Random(System.nanoTime());
        return PORT_MIN + random.nextInt(PORT_MAX - PORT_MIN + 1);
    }

    /**
     * Bucle de recepción de una sesión.
     *
     * <p>El socket y el fichero son locales a esta sesión; el estado global se
     * toca solo bajo {@link #LOCK} y solo si la generación sigue siendo la de
     * este hilo, para no pisar una captura nueva.</p>
     */
    private static void receive(ServerSocket server, File target, long mine, int port) {
        FileOutputStream out = null;
        try {
            // La parada o un arranque nuevo pueden haber llegado mientras el
            // hilo esperaba turno: en ese caso no se toca la carpeta ni se
            // trunca el volcado de la sesión que ya está en marcha.
            if (!running || socket != server) {
                return;
            }
            prepareCapture(target);
            if (!running || socket != server) {
                return;
            }
            out = new FileOutputStream(target, false);
            byte[] buffer = new byte[65536];
            // Tope de bytes aceptados en TODA la captura (no solo por
            // conexión): el cliente puede reconectar y volver a empezar.
            long totalBytes = 0L;
            boolean inputExhausted = false;
            // El bucle termina cuando esta sesión deja de ser la activa:
            // una parada seguida de un arranque no se pisa a sí misma.
            while (running && socket == server) {
                Socket session = null;
                try {
                    session = server.accept();
                    InetAddress peer = session.getInetAddress();
                    if (peer == null || !peer.isLoopbackAddress()) {
                        AppLog.log("Pcap",
                                "conexión rechazada: el cliente no es loopback");
                        session.close();
                        session = null;
                        continue;
                    }
                    // Una sola conexión activa. El receptor es de un solo hilo,
                    // así que no puede haber dos a la vez, pero se comprueba
                    // antes de publicar por si el estado cambiara.
                    synchronized (LOCK) {
                        if (client != null) {
                            AppLog.log("Pcap",
                                    "conexión rechazada: ya hay un cliente activo");
                            session.close();
                            session = null;
                            continue;
                        }
                    }
                    // Defensa en profundidad: el socket ya está ligado a
                    // 127.0.0.1, pero además se compara el UID del cliente con
                    // el de PCAPdroid. Si Android oculta /proc/net/tcp no hay UID
                    // que comparar: se acepta el flujo (decisión de producto, ver
                    // CHANGELOG 9.3.0) y se valida después por la cabecera PCAP;
                    // un UID resuelto distinto sí se rechaza. La ventana de
                    // aceptación es la de la propia sesión: solo se acepta
                    // mientras este hilo es el de la generación actual
                    // (start→stop) y con un único cliente activo.
                    int expected = collectorUid;
                    if (expected < 0) {
                        AppLog.log("Pcap", "conexión rechazada: no se pudo resolver"
                                + " el UID de PCAPdroid (¿está instalado?); sin UID"
                                + " no se puede validar el cliente");
                        session.close();
                        session = null;
                        continue;
                    }
                    int peerProcess = peerUid(session, port);
                    if (peerProcess < 0) {
                        // Android moderno puede ocultar /proc/net/tcp por SELinux.
                        // Sin UID no se puede comparar, pero el flujo se valida
                        // después por su cabecera PCAP; si un UID sí se resuelve
                        // y no es el de PCAPdroid, se rechaza abajo.
                        AppLog.log("Pcap", "UID del cliente no disponible"
                                + " (/proc/net/tcp oculto); se valida por cabecera PCAP");
                    } else if (peerProcess != expected) {
                        AppLog.log("Pcap", "conexión rechazada: UID " + peerProcess
                                + " no es el de PCAPdroid (" + expected + ")");
                        session.close();
                        session = null;
                        continue;
                    }
                    publishClient(session, mine);
                    try {
                        session.setReceiveBufferSize(4 * 1024 * 1024);
                    } catch (Exception error) {
                        AppLog.failure("CaptureReceiver", "CaptureReceiver#receive", error);
                        // el sistema decide el máximo real
                    }
                    try {
                        // Un cliente que se conecta y no manda nada no puede
                        // bloquear el único hilo del receptor para siempre.
                        // En cuanto llega un arranque válido se quita el
                        // tiempo límite: una captura puede estar minutos sin
                        // tráfico.
                        session.setSoTimeout(HEADER_TIMEOUT_MS);
                    } catch (Exception error) {
                        AppLog.failure("CaptureReceiver", "CaptureReceiver#receive", error);
                        // sin tiempo límite: se sigue igual
                    }
                    InputStream in = session.getInputStream();
                    // Los primeros 24 bytes se retienen hasta validar que el
                    // flujo es un pcap (o un registro suelto de PCAPdroid).
                    // Así no se escribe ni se parsea basura inyectada.
                    java.io.ByteArrayOutputStream opening =
                            new java.io.ByteArrayOutputStream(HEADER_BYTES);
                    boolean started = false;
                    int count;
                    while (running && socket == server && (count = in.read(buffer)) > 0) {
                        if (count <= 0) {
                            continue;
                        }
                        if (generation != mine) {
                            // Un start() nuevo ya tomó el relevo: este bloque
                            // es de la captura anterior y no debe contarse.
                            break;
                        }
                        bytes += count;
                        totalBytes += count;
                        if (totalBytes > MAX_SESSION_BYTES) {
                            AppLog.log("Pcap", "conexión descartada: la captura supera"
                                    + " el límite de "
                                    + (MAX_SESSION_BYTES / (1024L * 1024L)) + " MB");
                            inputExhausted = true;
                            break;
                        }
                        if (!started) {
                            int take = Math.min(HEADER_BYTES - opening.size(), count);
                            opening.write(buffer, 0, take);
                            if (opening.size() < HEADER_BYTES) {
                                continue;
                            }
                            byte[] head = opening.toByteArray();
                            if (!validStart(head, head.length)) {
                                AppLog.log("Pcap",
                                        "conexión descartada: el flujo no empieza por un pcap");
                                break;
                            }
                            started = true;
                            try {
                                session.setSoTimeout(0);
                            } catch (Exception error) {
                                AppLog.failure("CaptureReceiver",
                                        "CaptureReceiver#receive", error);
                                // sin tiempo límite: se sigue igual
                            }
                            store(out, head, 0, head.length);
                            decode(head, 0, head.length, mine);
                            if (take < count) {
                                store(out, buffer, take, count - take);
                                decode(buffer, take, count - take, mine);
                            }
                        } else {
                            store(out, buffer, 0, count);
                            decode(buffer, 0, count, mine);
                        }
                    }
                } catch (Exception error) {
                    if (socket == server) {
                        AppLog.log("Pcap",
                                "receptor: conexión cerrada: " + error);
                    }
                } finally {
                    if (session != null) {
                        try {
                            session.close();
                        } catch (Exception error) {
                            AppLog.failure("CaptureReceiver", "CaptureReceiver#receive", error);
                            // ya cerrada
                        }
                    }
                    clearClient(mine);
                }
                if (inputExhausted) {
                    break;
                }
            }
        } catch (Exception error) {
            if (socket == server) {
                AppLog.log("Pcap",
                        "receptor detenido por error: " + error);
            }
        } finally {
            try {
                if (out != null) {
                    out.close();
                }
            } catch (Exception error) {
                AppLog.failure("CaptureReceiver", "CaptureReceiver#receive", error);
                // nada
            }
            try {
                if (server != null) {
                    server.close();
                }
            } catch (Exception error) {
                AppLog.failure("CaptureReceiver", "CaptureReceiver#receive", error);
                // nada
            }
            // Solo se suelta el estado global si esta sigue siendo la sesión
            // activa: el hilo de una captura ya parada no apaga la siguiente.
            StopListener listener = null;
            synchronized (LOCK) {
                if (generation == mine) {
                    socket = null;
                    running = false;
                    receiverThread = null;
                    listener = stopListener;
                }
            }
            AppLog.log("Pcap",
                    "captura guardada: " + bytes + " bytes en " + target);
            // El hilo terminó por sí mismo (tope, error o socket muerto): el
            // servicio ya no tiene receptor y debe pararse. Una parada pedida
            // con stop() incrementa generation, así que no llega aquí.
            if (listener != null) {
                try {
                    listener.onReceiverStopped(mine);
                } catch (RuntimeException error) {
                    AppLog.failure("CaptureReceiver",
                            "CaptureReceiver#receive", error);
                }
            }
        }
    }

    /**
     * Prepara el volcado antes de abrirlo, ya en el hilo del receptor.
     *
     * <p>Crea la carpeta, poda los archivos viejos y archiva el volcado
     * anterior en vez de truncarlo: un reinicio rápido no pierde la captura
     * previa. Antes estos pasos corrían en el hilo que llama a
     * {@link #start(Context)}, que es el principal desde
     * {@code onStartCommand}.</p>
     */
    private static void prepareCapture(File target) {
        File dir = target.getParentFile();
        if (dir != null && !dir.exists()) {
            dir.mkdirs();
        }
        if (dir != null) {
            pruneCaptures(dir);
        }
        if (!target.exists() || target.length() <= 0L) {
            return;
        }
        File archived = new File(target.getParentFile(),
                "captura-" + System.currentTimeMillis() + ".pcap");
        if (target.renameTo(archived)) {
            AppLog.log("Pcap",
                    "captura anterior archivada: " + archived.getName());
        } else {
            // Sin archivo no se borra: el volcado anterior se conserva hasta
            // que la captura nueva lo trunque al empezar.
            AppLog.log("Pcap",
                    "no se pudo archivar captura.pcap; se conserva el volcado"
                            + " anterior");
        }
    }

    /**
     * UID del proceso dueño del socket cliente, o -1 si no se puede saber.
     *
     * <p>Busca en {@code /proc/net/tcp} la entrada cuyo puerto local es el
     * remoto del socket aceptado y cuyo destino es este receptor (puerto real
     * ligado, no una constante). La columna {@code uid} (índice 7) es la del
     * proceso que abrió el socket. No se usa para nada más y no se registra
     * ninguna dirección.</p>
     *
     * @param port puerto real de escucha de esta sesión
     */
    private static int peerUid(Socket session, int port) {
        int clientPort = session.getPort();
        if (clientPort <= 0) {
            return -1;
        }
        java.io.BufferedReader reader = null;
        try {
            reader = new java.io.BufferedReader(new java.io.FileReader("/proc/net/tcp"));
            reader.readLine(); // cabecera
            String line;
            while ((line = reader.readLine()) != null) {
                String[] columns = line.trim().split("\\s+");
                if (columns.length < 8) {
                    continue;
                }
                int localColon = columns[1].lastIndexOf(':');
                int remoteColon = columns[2].lastIndexOf(':');
                if (localColon <= 0 || remoteColon <= 0) {
                    continue;
                }
                int localPort;
                int remotePort;
                try {
                    localPort = Integer.parseInt(columns[1].substring(localColon + 1), 16);
                    remotePort = Integer.parseInt(columns[2].substring(remoteColon + 1), 16);
                } catch (NumberFormatException notHex) {
                    continue;
                }
                if (localPort != clientPort || remotePort != port) {
                    continue;
                }
                try {
                    return Integer.parseInt(columns[7]);
                } catch (NumberFormatException notNumber) {
                    return -1;
                }
            }
        } catch (Exception unavailable) {
            // /proc/net/tcp puede estar oculto por SELinux: sin UID.
            return -1;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Exception ignored) {
                    // nada
                }
            }
        }
        return -1;
    }

    /** UID de PCAPdroid, o -1 si no está instalado o no se puede leer. */
    private static int resolveCollectorUid(Context context) {
        try {
            return context.getPackageManager()
                    .getApplicationInfo(CaptureControl.PCAPDROID, 0).uid;
        } catch (Exception unavailable) {
            return -1;
        }
    }

    /**
     * ¿El flujo empieza por un pcap válido?
     *
     * <p>Acepta las dos formas que produce PCAPdroid: cabecera global de 24
     * bytes con el magic little-endian, o —en el exportador de 2.0 y
     * posteriores— directamente un registro de 16 bytes cuyo {@code incl_len}
     * coincide con {@code orig_len} y cuyo paquete empieza por una trama
     * plausible. Es la misma firma que usa {@code PcapStream}.</p>
     */
    private static boolean validStart(byte[] head, int length) {
        if (head == null || length < 17) {
            return false;
        }
        int magic = leInt(head, 0);
        if (magic == 0xa1b2c3d4 || magic == 0xa1b23c4d) {
            return length >= HEADER_BYTES;
        }
        int incl = leInt(head, 8);
        int orig = leInt(head, 12);
        if (incl <= 0 || incl > 262144 || orig != incl) {
            return false;
        }
        int first = head[16] & 0xf0;
        return first == 0x40 || first == 0x00 || first == 0x80 || first == 0xf0;
    }

    /** Entero little-endian de 4 bytes en {@code data[offset]}. */
    private static int leInt(byte[] data, int offset) {
        return (data[offset] & 0xff)
                | ((data[offset + 1] & 0xff) << 8)
                | ((data[offset + 2] & 0xff) << 16)
                | ((data[offset + 3] & 0xff) << 24);
    }

    /** Escribe en el volcado respetando el tope de 64 MB (una sola vez). */
    private static void store(FileOutputStream out, byte[] data, int offset, int length)
            throws IOException {
        if (pcapFull) {
            return;
        }
        if (bytes > MAX_PCAP_BYTES) {
            pcapFull = true;
            AppLog.log("Pcap", "volcado completo ("
                    + (MAX_PCAP_BYTES / (1024L * 1024L))
                    + " MB): se deja de escribir en disco");
            return;
        }
        out.write(data, offset, length);
    }

    /**
     * Pasa un bloque al parser sin que un flujo corrupto corte la captura:
     * {@code Throwable} y no {@code Exception}, para que tampoco escapen los
     * {@code Error}.
     *
     * <p>BAJO-02: solo se acepta el bloque si esta sigue siendo la generación
     * activa. Así el hilo de una captura vieja que estaba decodificando cuando
     * se hizo {@code STREAM.reset()} no mete datos de la captura anterior en la
     * nueva (el reset ya limpió la cabecera y los contadores).</p>
     */
    private static void decode(byte[] data, int offset, int length, long mine) {
        if (generation != mine) {
            return;
        }
        try {
            STREAM.feed(java.util.Arrays.copyOfRange(data, offset, offset + length));
        } catch (Throwable bad) {
            discarded++;
            AppLog.log("Pcap", "bloque descartado #" + discarded + ": " + bad);
        }
    }

    /** Publica el cliente activo solo si la sesión sigue siendo la actual. */
    private static void publishClient(Socket session, long mine) {
        synchronized (LOCK) {
            if (generation == mine) {
                client = session;
            }
        }
    }

    /** Suelta el cliente activo solo si la sesión sigue siendo la actual. */
    private static void clearClient(long mine) {
        synchronized (LOCK) {
            if (generation == mine) {
                client = null;
            }
        }
    }

    /**
     * Borra los volcados archivados que ya no hacen falta.
     *
     * <p>Cada captura archiva la anterior como {@code captura-<epoch>.pcap} y no
     * había nada que los borrase: el tráfico crudo del juego (con el payload
     * completo) se quedaba para siempre y llenaba el almacenamiento. Se
     * conservan los tres más recientes y nada de más de 7 días.</p>
     */
    private static void pruneCaptures(File dir) {
        File[] archives = dir.listFiles(new java.io.FilenameFilter() {
            @Override
            public boolean accept(File folder, String name) {
                return name.startsWith("captura-") && name.endsWith(".pcap");
            }
        });
        if (archives == null || archives.length == 0) {
            return;
        }
        java.util.Arrays.sort(archives, new java.util.Comparator<File>() {
            @Override
            public int compare(File left, File right) {
                return Long.compare(right.lastModified(), left.lastModified());
            }
        });
        long limit = System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L;
        int deleted = 0;
        for (int i = 0; i < archives.length; i++) {
            boolean tooOld = archives[i].lastModified() < limit;
            if (i < 3 && !tooOld) {
                continue;
            }
            if (archives[i].delete()) {
                deleted++;
            }
        }
        if (deleted > 0) {
            AppLog.log("Pcap",
                    "volcados archivados borrados: " + deleted);
        }
    }

    /**
     * Para la captura <b>sin esperar</b>: cierra el servidor y el cliente, que
     * desbloquean {@code accept()/read()}, y el hilo sale solo. Antes se hacía
     * {@code join(1500)} en el hilo que llamaba, así que parar la captura
     * podía congelar la interfaz hasta segundo y medio para nada.
     *
     * <p>Comparte {@link #LOCK} con {@code start()}: el socket que se anula es
     * exactamente el que se leyó en esta sección crítica, no uno recién creado
     * por un arranque simultáneo.</p>
     */
    public static void stop() {
        synchronized (LOCK) {
            running = false;
            ServerSocket active = socket;
            socket = null;
            Socket open = client;
            client = null;
            // La sesión deja de ser la actual: el hilo que salga no tocará el
            // estado de una captura nueva.
            generation++;
            // Se cierran DENTRO del lock: si un start() se cruzara justo
            // después, el puerto todavía estaría ocupado y su bind fallaría
            // (SO_REUSEADDR no permite dos escuchas activas en el mismo puerto).
            if (active != null) {
                try {
                    active.close();
                } catch (Exception error) {
                    AppLog.failure("CaptureReceiver", "CaptureReceiver#stop", error);
                    // ya cerrado
                }
            }
            if (open != null) {
                try {
                    open.close();
                } catch (Exception error) {
                    AppLog.failure("CaptureReceiver", "CaptureReceiver#stop", error);
                    // ya cerrado
                }
            }
        }
    }

    /**
     * Registra (o quita, con {@code null}) el aviso de parada automática.
     *
     * <p>Lo pone el servicio antes de arrancar el receptor y lo quita en
     * {@code onDestroy}.</p>
     */
    public static void setStopListener(StopListener listener) {
        stopListener = listener;
    }

    /** ¿Sigue siendo {@code session} la generación de la captura activa? */
    public static boolean isCurrentSession(long session) {
        synchronized (LOCK) {
            return generation == session;
        }
    }

    public static boolean isRunning() {
        return running;
    }

    /**
     * ¿Hay un cliente aceptado y validado (PCAPdroid conectado) ahora mismo?
     *
     * <p>Lo usa el vigilante de captura: con el receptor vivo y el cliente
     * conectado no se reinicia nada aunque aún no hayan llegado bytes (el
     * mercado puede estar tranquilo).</p>
     */
    public static boolean hasClient() {
        synchronized (LOCK) {
            return client != null;
        }
    }

    public static long receivedBytes() {
        return bytes;
    }

    public static File currentFile() {
        return current;
    }

    public static com.dsh.albiontracker.data.photon.PcapStream stream() {
        return STREAM;
    }
}
