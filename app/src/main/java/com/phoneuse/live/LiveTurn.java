package com.phoneuse.live;

/** Reject out-of-order callbacks and keep the final answer even when the stream clears. */
public final class LiveTurn {
    private long id;
    private boolean open;
    private String text = "";
    public synchronized long begin() { open=true; text=""; return ++id; }
    public synchronized boolean update(long key, String fullText) {
        if (!open || key!=id) return false;
        text=fullText;
        return true;
    }
    public synchronized boolean finish(long key, String result) {
        if (!open || key!=id) return false;
        if (result!=null && !result.trim().isEmpty()) text=result;
        open=false;
        return true;
    }
    public synchronized void cancel() { id++; open=false; text=""; }
    public synchronized String text() { return text; }
}
