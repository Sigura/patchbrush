package com.patchbrush.migan;

import android.content.Context;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.LiteRtException;
import com.google.ai.edge.litert.TensorBuffer;

import java.util.List;

/** A model from the assets. Use it from one thread. */
public final class LiteRtModel implements ImageModel {
    private final CompiledModel model;
    private final List<TensorBuffer> inputs;
    private final List<TensorBuffer> outputs;

    public static ImageModel miGan(Context context) throws ModelException {
        return new LiteRtModel(context, "migan.tflite", Accelerator.GPU);
    }

    public static ImageModel magicTouch(Context context, boolean onGpu) throws ModelException {
        return new LiteRtModel(context, "magic_touch.tflite", onGpu ? Accelerator.GPU : Accelerator.CPU);
    }

    private LiteRtModel(Context context, String asset, Accelerator accelerator) throws ModelException {
        CompiledModel created = null;
        List<TensorBuffer> in = List.of();
        try {
            created = CompiledModel.Companion.create(context.getAssets(), asset, new CompiledModel.Options(accelerator));
            in = created.createInputBuffers();
            outputs = created.createOutputBuffers();
        } catch (LiteRtException e) {
            in.forEach(TensorBuffer::close);
            if (created != null) created.close();
            throw new ModelException(e);
        }
        model = created;
        inputs = in;
    }

    @Override
    public boolean isFullyOnGpu() throws ModelException {
        try {
            return model.isNonCpuFullyAccelerated();
        } catch (LiteRtException e) {
            throw new ModelException(e);
        }
    }

    @Override
    public float[] run(float[] input) throws ModelException {
        try {
            inputs.get(0).writeFloat(input);
            model.run(inputs, outputs);
            return outputs.get(0).readFloat();
        } catch (LiteRtException e) {
            throw new ModelException(e);
        }
    }

    @Override
    public void close() {
        inputs.forEach(TensorBuffer::close);
        outputs.forEach(TensorBuffer::close);
        model.close();
    }
}
