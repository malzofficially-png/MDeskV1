package com.phoneuse.live;

import java.util.Arrays;
import java.util.Random;

/** Standalone deterministic checks. Synthetic audio cannot measure real-world wake-word accuracy. */
public final class LiveCoreChecks {
    private static int count = 0;
    private static void check(boolean result, String label) {
        if (!result) throw new AssertionError(label);
        count++;
        System.out.println("PASS  " + label);
    }
    private static short[] tone(int frames, double pitch, int amp, int seed) {
        Random random = new Random(seed);
        short[] pcm = new short[frames * VoiceGate.BLOCK];
        double angle = 0;
        for (int i=0; i<pcm.length; i++) {
            double t = (double)i/pcm.length;
            double f = pitch * (t < .32 ? 1 : t < .65 ? 1.7 : 1.28);
            angle += 2*Math.PI*f/VoiceGate.RATE;
            pcm[i] = (short)(amp*(Math.sin(angle) + .28*Math.cos(2*angle)) + random.nextGaussian()*23);
        }
        return pcm;
    }
    public static void main(String[] args) {
        count = 0;
        short[] quiet = new short[320];
        short[] loud = tone(1, 455, 7500, 0);
        VoiceGate gate = new VoiceGate(800);
        for (int i=0; i<10000; i++) gate.push(quiet);
        check(!gate.started(), "silence stays local");
        gate.push(loud);
        gate.push(quiet);
        check(!gate.started(), "one click rejected");
        int edges=0;
        for (int i=0;i<4;i++) if (gate.push(loud)) edges++;
        check(gate.started() && edges==1, "single rising edge at 80 ms");
        short[] lead = gate.lead();
        check(lead.length==5120 && Arrays.equals(loud,Arrays.copyOfRange(lead,lead.length-320,lead.length)), "320 ms bounded prefix includes onset");
        for (int i=0;i<39;i++) gate.push(quiet);
        check(!gate.done(),"short pause preserved");
        check(!gate.push(loud) && gate.trailing()==0, "resume without duplicate trigger");
        for (int i=0;i<40;i++) gate.push(quiet);
        check(gate.done(),"800 ms end of utterance");
        VoiceGate cap = new VoiceGate(1600);
        for(int i=0;i<1504;i++) cap.push(loud);
        check(cap.done(),"30 s input bound");
        check(VoiceGate.features(new short[16000]).length==0,"silence rejected in enrolment");
        check(VoiceGate.features(tone(8,450,7000,1)).length==0,"too short to enrol");
        check(VoiceGate.features(tone(115,450,7000,1)).length==0,"too long to enrol");
        float[][] templates = {VoiceGate.features(tone(40,340,6500,1)), VoiceGate.features(tone(44,340,6000,2)),
            VoiceGate.features(tone(41,340,5000,3))};
        float[] similar = VoiceGate.features(tone(38,340,4000,4));
        float[] other = VoiceGate.features(tone(38,1660,4000,5));
        check(VoiceGate.matches(similar,templates,.38), "DTW matches speed and gain variants of synthetic phrase");
        check(!VoiceGate.matches(other,templates,.38), "different spectral pattern rejected");
        check(!VoiceGate.matches(similar,new float[][]{similar,other,other},.38), "one matching profile is insufficient");
        check(!VoiceGate.matches(new float[0],templates,.38), "empty input cannot activate");
        LiveTurn t = new LiveTurn();
        long id = t.begin();
        check(t.update(id,"first") && t.text().equals("first"), "first chunk visible");
        check(t.update(id,"") && t.text().isEmpty(),"draft reset");
        t.update(id,"short");
        check(t.finish(id, "full answer") && t.text().equals("full answer"), "final replaces throttled draft");
        check(!t.update(id,"") && !t.finish(id,"dup") && t.text().equals("full answer"),"clear and duplicate final ignored");
        long next = t.begin();
        check(!t.update(id, "late") && t.finish(next,"complete"), "non-streaming answer and old event");
        long more = t.begin();
        t.update(more,"abc");
        check(t.finish(more,null) && t.text().equals("abc"),"null final preserves streamed text");
        long last = t.begin();
        t.cancel();
        check(!t.update(last,"late") && !t.finish(last,"late") && t.text().isEmpty(),"cancel invalidates callbacks");
        System.out.println(count + " checks passed");
    }
}
