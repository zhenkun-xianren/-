package com.sr71.camerabench;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.List;
import ai.onnxruntime.*;

final class Detector implements Inference {
    final Yolo yolo=new Yolo();
    private final OrtEnvironment env=OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final String key;
    private final FloatBuffer input=ByteBuffer.allocateDirect(416*416*3*4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();
    private float[] predictions;

    Detector(Context ctx) throws Exception {
        try(InputStream src=ctx.getAssets().open("yolov8n_416.onnx");
            OrtSession.SessionOptions opts=new OrtSession.SessionOptions()){
            ByteArrayOutputStream bytes=new ByteArrayOutputStream(12800000);
            byte[] chunk=new byte[65536];int n;
            while((n=src.read(chunk))!=-1)bytes.write(chunk,0,n);
            opts.setIntraOpNumThreads(Math.min(3,Runtime.getRuntime().availableProcessors()));
            opts.setInterOpNumThreads(1);
            opts.addConfigEntry("session.intra_op.allow_spinning","0");
            session=env.createSession(bytes.toByteArray(),opts);
            key=session.getInputNames().iterator().next();
        }
    }
    public List<Box> detect(int[] pixels) throws OrtException {
        input.clear();input.put(yolo.input(pixels));input.rewind();
        try(OnnxTensor tensor=OnnxTensor.createTensor(env,input,new long[]{1,3,416,416});
            OrtSession.Result out=session.run(Collections.singletonMap(key,tensor))){
            OnnxTensor z=(OnnxTensor)out.get(0);
            long[] dims=z.getInfo().getShape();
            if(dims.length!=3||dims[0]!=1||dims[1]!=84)throw new IllegalStateException("Shape");
            FloatBuffer raw=z.getFloatBuffer();
            if(predictions==null||predictions.length!=raw.remaining())predictions=new float[raw.remaining()];
            raw.get(predictions);
            return Yolo.decode(predictions,(int)dims[2]);
        }
    }
    public void close() throws OrtException {session.close();}
}
