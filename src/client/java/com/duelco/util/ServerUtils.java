package com.duelco.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

public class ServerUtils {
    private static final String LORDS_ADDRESS = "lords.rawb.tv";

    /** Whether the current connection is to the Lords of Minecraft 2 server. False in singleplayer. */
    public static boolean isLordsServer() {
        return isLordsServer(Minecraft.getInstance().getConnection());
    }

    public static boolean isLordsServer(ClientPacketListener connection) {
        if (connection == null || connection.getServerData() == null) return false;
        String ip = connection.getServerData().ip;
        return ip.startsWith(LORDS_ADDRESS) || isLocal(ip);
    }

    /** A server on this computer: a local test copy of Lords running its plugins counts as Lords too. */
    private static boolean isLocal(String ip) {
        String host = ip.startsWith("[") ? ip.substring(1, Math.max(1, ip.indexOf(']'))) : ip.split(":")[0];
        return host.equalsIgnoreCase("localhost") || host.startsWith("127.") || host.equals("::1");
    }
}
