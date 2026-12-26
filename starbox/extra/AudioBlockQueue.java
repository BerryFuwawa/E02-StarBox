package com.e02.starbox.preview;

/** Carries PCM and its capture position through two preallocated blocks in FIFO order. */
public final class AudioBlockQueue {
    static final class Block {
        final short[] samples;
        int size;
        long captureFrame;
        long readAt;

        Block(int frames) {
            samples = new short[frames];
        }
    }

    private final Block[] blocks;
    private int head;
    private int count;
    private boolean closed;
    public volatile int highWater;
    public volatile long waits;
    public volatile long starves;

    public AudioBlockQueue(int frames) {
        if (frames <= 0) throw new IllegalArgumentException();
        blocks = new Block[]{new Block(frames), new Block(frames)};
    }

    synchronized boolean put(short[] source, int size, long captureFrame, long readAt,
                             long timeoutMs) throws InterruptedException {
        if (size < 0 || size > blocks[0].samples.length || size > source.length) {
            throw new IllegalArgumentException();
        }
        long until = System.nanoTime() + timeoutMs * 1000000;
        while (count == blocks.length && !closed) {
            waits++;
            long left = until - System.nanoTime();
            if (left <= 0) return false;
            wait(Math.max(1, left / 1000000));
        }
        if (closed) return false;
        Block block = blocks[(head + count) % blocks.length];
        System.arraycopy(source, 0, block.samples, 0, size);
        block.size = size;
        block.captureFrame = captureFrame;
        block.readAt = readAt;
        count++;
        highWater = Math.max(highWater, count);
        notifyAll();
        return true;
    }

    synchronized int take(Block target, long timeoutMs) throws InterruptedException {
        long until = System.nanoTime() + timeoutMs * 1000000;
        while (count == 0 && !closed) {
            long left = until - System.nanoTime();
            if (left <= 0) {
                starves++;
                return 0;
            }
            wait(Math.max(1, left / 1000000));
        }
        if (closed) return -1;
        Block block = blocks[head];
        if (target.samples.length < block.size) throw new IllegalArgumentException();
        System.arraycopy(block.samples, 0, target.samples, 0, block.size);
        target.captureFrame = block.captureFrame;
        target.readAt = block.readAt;
        head = (head + 1) % blocks.length;
        count--;
        notifyAll();
        return block.size;
    }

    public synchronized void close() {
        closed = true;
        count = 0;
        notifyAll();
    }
}
