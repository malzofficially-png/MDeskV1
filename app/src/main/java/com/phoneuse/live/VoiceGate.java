package com.phoneuse.live;

import java.util.Arrays;

/** 16 kHz mono. All decisions are made in 20 ms blocks, independently of UI timing. */
public final class VoiceGate {
    public static final int RATE = 16000, BLOCK = 320;
    private static final int LEAD = 16;
    private final short[] ring = new short[LEAD * BLOCK];
    private int write, filled, loud, quiet, age;
    private final int tail;
    private double floor = 64;
    private boolean triggered;
    private float level;

    public VoiceGate(int silenceMs) { tail = Math.max(10, silenceMs / 20); }
    public float level() { return level; }
    public boolean started() { return triggered; }
    public boolean done() { return triggered && (quiet >= tail || age >= 1500); }
    public int trailing() { return quiet; }

    /** Only the rising edge returns true. Pre-roll already contains the triggering frame. */
    public boolean push(short[] frame) {
        if (frame.length != BLOCK) throw new IllegalArgumentException();
        double sum = 0;
        for (short s : frame) sum += (double)s * s;
        double rms = Math.sqrt(sum / BLOCK);
        level = (float)Math.min(1, Math.log1p(rms / 100) / 4.25);
        boolean speech = rms > Math.max(190, floor * (triggered ? 1.95 : 3.0));
        if (triggered) {
            age++;
            quiet = speech ? 0 : quiet + 1;
            return false;
        }
        System.arraycopy(frame, 0, ring, write, BLOCK);
        write = (write + BLOCK) % ring.length;
        filled = Math.min(ring.length, filled + BLOCK);
        if (!speech) floor = .95 * floor + .05 * rms;
        loud = speech ? loud + 1 : 0;
        if (loud < 4) return false;
        triggered = true;
        return true;
    }

    public short[] lead() {
        short[] out = new short[filled];
        int start = (write + ring.length - filled) % ring.length;
        int n = Math.min(filled, ring.length - start);
        System.arraycopy(ring, start, out, 0, n);
        System.arraycopy(ring, 0, out, n, filled - n);
        return out;
    }

    /** Log spectral bands on a Hann window, centred and unit-normalised for microphone gain.
     * Store feature vectors only. This is a personal phrase matcher, not speaker authentication. */
    public static final int BANDS = 18;
    private static final double[] COEFF = new double[BANDS], WINDOW = new double[BLOCK];
    static {
        for (int i = 0; i < BANDS; i++)
            COEFF[i] = 2 * Math.cos(2 * Math.PI * (110 * Math.pow(44, i / (BANDS - 1.0))) / RATE);
        for (int i = 0; i < BLOCK; i++) WINDOW[i] = .5 - .5 * Math.cos(2 * Math.PI * i / (BLOCK - 1));
    }
    public static float[] features(short[] pcm) {
        int frames = pcm.length / BLOCK;
        double[] energy = new double[frames];
        double peak = 0;
        for (int i=0; i<frames; i++) {
            for (int k=0; k<BLOCK; k++) {
                double s = pcm[i * BLOCK + k];
                energy[i] += s*s;
            }
            peak = Math.max(peak, energy[i]);
        }
        double edge = Math.max(120.0 * 120 * BLOCK, peak * .008);
        int lo = 0, hi = frames;
        while (lo < hi && energy[lo] < edge) lo++;
        while (hi > lo && energy[hi - 1] < edge) hi--;
        if (hi - lo < 15 || hi - lo > 105) return new float[0];
        float[] out = new float[(hi-lo)*BANDS];
        for (int i=lo; i<hi; i++) {
            int offset = (i-lo) * BANDS;
            double mean = 0;
            for (int b=0; b<BANDS; b++) {
                double s1=0, s2=0;
                for (int k=0; k<BLOCK; k++) {
                    int pos = i*BLOCK+k;
                    double input = pcm[pos] - .94 * (pos == 0 ? 0 : pcm[pos-1]);
                    double s = input*WINDOW[k] + COEFF[b]*s1 - s2;
                    s2=s1; s1=s;
                }
                double v = Math.log1p(Math.max(0, s1*s1 + s2*s2 - COEFF[b]*s1*s2));
                out[offset+b] = (float)v;
                mean += v / BANDS;
            }
            double norm = 1e-8;
            for (int b=0; b<BANDS; b++) {
                out[offset+b] -= (float)mean;
                norm += out[offset+b] * out[offset+b];
            }
            for (int b=0; b<BANDS; b++) out[offset+b] /= (float)Math.sqrt(norm);
        }
        // Remove persistent spectral colour (microphone, room) before comparing temporal contours.
        double[] centre = new double[BANDS];
        for (int j=0; j<out.length; j++) centre[j%BANDS] += out[j] / (hi-lo);
        for (int k=0; k<out.length; k+=BANDS) {
            double norm=1e-8;
            for (int j=0;j<BANDS;j++) {
                out[k+j]-=(float)(.78*centre[j]);
                norm += out[k+j]*out[k+j];
            }
            for(int j=0;j<BANDS;j++) out[k+j]/=(float)Math.sqrt(norm);
        }
        return out;
    }
    /** Banded dynamic time warping. Penalise excessive stretching and reject duration outliers. */
    public static double distance(float[] a, float[] b) {
        int n=a.length/BANDS, m=b.length/BANDS;
        if (Math.min(n,m)<15 || Math.max(n,m)>105 || Math.max(n,m)>1.30*Math.min(n,m)) return 2;
        double[] prev=new double[m+1], cur=new double[m+1];
        Arrays.fill(prev, 1e6); prev[0]=0;
        for (int i=1; i<=n; i++) {
            Arrays.fill(cur, 1e6);
            int center = i*m/n;
            for (int j=Math.max(1, center-10); j<=Math.min(m, center+10); j++) {
                double cost=1;
                for (int k=0;k<BANDS;k++) cost -= a[(i-1)*BANDS+k]*b[(j-1)*BANDS+k];
                cur[j] = Math.max(0,cost)+Math.min(prev[j-1], .1+Math.min(prev[j],cur[j-1]));
            }
            double[] tmp=prev; prev=cur; cur=tmp;
        }
        return prev[m]/Math.max(n,m);
    }
    public static boolean matches(float[] input, float[][] templates, double threshold) {
        int votes=0;
        for (float[] sample : templates) if (distance(input, sample) <= threshold) votes++;
        return votes >= 2;
    }
}
