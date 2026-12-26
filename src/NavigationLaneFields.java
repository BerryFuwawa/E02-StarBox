package com.e02.rootconsole;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/** Typed lane input, with no property IDs, raw payload or mutable caller-owned arrays. */
public final class NavigationLaneFields {
    private final int[] background, recommended;
    private final List<Integer> vector;
    public NavigationLaneFields(int[] background, int[] recommended) {
        if (background == null || recommended == null) throw new IllegalArgumentException("MISSING_LANES");
        if(background.length<1||background.length>NavigationLaneCodec.MAX_LANES||recommended.length!=background.length)
            throw new IllegalArgumentException("INVALID_LANE_COUNT");
        this.background = background.clone(); this.recommended = recommended.clone();
        int[] encoded = NavigationLaneCodec.encode(this.background, this.recommended);
        Integer[] boxed = new Integer[encoded.length];
        for (int i = 0; i < encoded.length; i++) boxed[i] = encoded[i];
        vector = NavigationLaneState.copy(Arrays.asList(boxed));
    }
    private NavigationLaneFields() {
        background = recommended = new int[0];
        vector = NavigationLaneState.clear();
    }
    public static NavigationLaneFields clear() { return new NavigationLaneFields(); }
    public int count() { return background.length; }
    List<Integer> vector() { return vector; }
    void write(DataOutputStream out) throws IOException {
        out.writeInt(background.length);
        for (int i = 0; i < background.length; i++) { out.writeInt(background[i]); out.writeInt(recommended[i]); }
    }
    static NavigationLaneFields read(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n == 0) return clear();
        if (n < 0 || n > NavigationLaneCodec.MAX_LANES) throw new IOException("NAV_LANE_COUNT");
        int[] back = new int[n], front = new int[n];
        for (int i = 0; i < n; i++) { back[i] = in.readInt(); front[i] = in.readInt(); }
        try { return new NavigationLaneFields(back, front); }
        catch (IllegalArgumentException invalid) { throw new IOException("NAV_LANES_INVALID", invalid); }
    }
}
