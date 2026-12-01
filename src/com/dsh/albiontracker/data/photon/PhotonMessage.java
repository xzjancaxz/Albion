package com.dsh.albiontracker.data.photon;

import java.util.Map;

/** Mensaje fiable ya decodificado. */
public final class PhotonMessage {
    public int type;
    public int opCode = -1;
    public int responseCode = -1;
    public int eventCode = -1;
    public Map<Integer, Object> params;
    /** Primeros bytes del mensaje, para diagnóstico. */
    public String rawHead = "";
}
