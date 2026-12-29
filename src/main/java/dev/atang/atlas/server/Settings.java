package dev.atang.atlas.server;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

public record Settings(int globalKiB, int playerKiB, int maxPlayers, int scanSeconds,
                       int chunksPerSecond, int cooldownSeconds, boolean opsOnly, Set<String> dimensions) {
    public static Settings load(Path file) throws IOException {
        Properties p = new Properties();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file)) { p.load(r); }
        } else {
            Files.createDirectories(file.getParent());
            Files.writeString(file, """
                # Xaero Atlas Sync. Restart server after editing.
                # Shared upload ceiling and per-player ceiling (KiB/s). 128 KiB/s is ~1.05 Mbit/s.
                uploadKiBps=128
                perPlayerKiBps=64
                # Optional sustained upload speed in decimal Mbit/s. Zero means unknown.
                # If provided, also cap all Atlas traffic at this percentage of the uplink.
                uplinkMbps=0
                maxUplinkPercent=20
                maxTransfers=8
                requestCooldownSeconds=3
                # Background reads of already saved FULL chunks only.
                chunksPerSecond=256
                rescanSeconds=120
                # All eligible players can see generated terrain, including other bases.
                # Leave dimensions blank for all, or list comma-separated dimension IDs.
                operatorsOnly=false
                dimensions=
                """, StandardOpenOption.CREATE_NEW);
        }
        String ops = p.getProperty("operatorsOnly", "false").trim();
        if (!ops.equalsIgnoreCase("true") && !ops.equalsIgnoreCase("false"))
            throw new IOException("Invalid operatorsOnly");
        Set<String> dims = Arrays.stream(p.getProperty("dimensions", "").split(","))
            .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
        int global = number(p,"uploadKiBps",128,4,32768);
        int share = number(p,"maxUplinkPercent",20,1,90);
        double megabits;
        try { megabits = Double.parseDouble(p.getProperty("uplinkMbps","0").trim()); }
        catch (NumberFormatException e) { throw new IOException("Invalid uplinkMbps",e); }
        if (!Double.isFinite(megabits) || megabits < 0) throw new IOException("Invalid uplinkMbps");
        if (megabits > 0) {
            int limited = (int)Math.floor(megabits * 1_000_000 / (8*1024) * share / 100);
            if (limited < 4) throw new IOException("Atlas uplink share is below the 4 KiB/s minimum");
            global = Math.min(global,limited);
        }
        int personal = Math.min(global,number(p,"perPlayerKiBps",64,4,32768));
        return new Settings(global, personal,
                number(p,"maxTransfers",8,1,128), number(p,"rescanSeconds",120,10,86400),
                number(p,"chunksPerSecond",256,8,10000), number(p,"requestCooldownSeconds",3,1,300),
                Boolean.parseBoolean(ops), dims);
    }

    public boolean allows(String id) { return dimensions.isEmpty() || dimensions.contains(id); }

    private static int number(Properties p, String key, int fallback, int min, int max) throws IOException {
        try {
            int value = Integer.parseInt(p.getProperty(key, Integer.toString(fallback)).trim());
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) {}
        throw new IOException("Invalid " + key + " (expected " + min + ".." + max + ")");
    }
}
