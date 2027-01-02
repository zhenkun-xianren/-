package com.sr71.camerabench;

import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import org.json.*;

final class CalibrationFile {
    static Profile read(InputStream stream) throws Exception {
        byte[] bytes=new byte[2048];int n;
        ByteArrayOutputStream raw=new ByteArrayOutputStream();
        while((n=stream.read(bytes))!=-1){
            if(raw.size()+n>16000)throw new IllegalArgumentException();
            raw.write(bytes,0,n);
        }
        JSONObject file=new JSONObject(raw.toString("UTF-8"));
        JSONObject c=file.getJSONObject("context");
        JSONArray p=file.getJSONArray("points");
        Profile.require(file.getString("format").equals("rear-range-v2")&&p.length()==3&&
            c.getInt("width")==768&&c.getInt("height")==432);
        double[][] pts=new double[3][2];
        for(int i=0;i<3;i++){
            pts[i][0]=p.getJSONObject(i).getDouble("d");pts[i][1]=p.getJSONObject(i).getDouble("y");
        }
        double[] line=null;
        if(file.has("transverse")){
            JSONObject t=file.getJSONObject("transverse"),l=t.getJSONObject("left"),r=t.getJSONObject("right");
            line=new double[]{t.getDouble("depth"),t.getDouble("center"),l.getDouble("x"),
                    l.getDouble("offset"),r.getDouble("x"),r.getDouble("offset")};
        }
        return new Profile(c.getString("cameraId"),c.getString("poseId"),c.getInt("sourceWidth"),
                c.getInt("sourceHeight"),pts,line);
    }
}
