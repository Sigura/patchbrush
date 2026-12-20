package com.patchbrush.migan;

/** Turns the input planes of MI-GAN into its output planes. */
public interface FillModel extends AutoCloseable {
    /** Whether the GPU runs every part of the model. */
    boolean isFullyOnGpu() throws ModelException;

    float[] run(float[] input) throws ModelException;

    @Override
    void close();
}
