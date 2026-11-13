package dev.fabricprofiler.metrics;

/** A single tick that took longer than the configured threshold, with what it spent its time on. */
public record Spike(long time, double ms, double[] sections, double chunkWait, Breakdown breakdown) {}
