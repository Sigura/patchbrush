package com.patchbrush.migan;

/** A model that turns an image into another image or a mask. */
public interface ImageModel extends AutoCloseable {
    /** Whether the GPU runs every part of the model. */
    boolean isFullyOnGpu() throws ModelException;

    float[] run(float[] input) throws ModelException;

    @Override
    void close();
}
