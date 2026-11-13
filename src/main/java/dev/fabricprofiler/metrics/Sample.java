package dev.fabricprofiler.metrics;

/** One point in time: a value for every {@link Field}, plus the load of each CPU core (percent). */
public final class Sample {
    public final long time;
    public final double[] values;
    public final double[] cores;

    public Sample(long time, double[] values, double[] cores) {
        this.time = time;
        this.values = values;
        this.cores = cores == null ? new double[0] : cores;
    }

    public double get(Field field) {
        return values[field.ordinal()];
    }
}
