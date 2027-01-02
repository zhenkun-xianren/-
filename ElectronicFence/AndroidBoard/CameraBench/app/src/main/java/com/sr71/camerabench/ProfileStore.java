package com.sr71.camerabench;

import android.content.Context;
import android.net.Uri;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Locale;
import java.util.zip.CRC32;

// Private persistent storage, two rotating records per stream and video geometry.
final class ProfileStore {
    private final File[] slots=new File[2];
    private final int width,height;
    ProfileStore(Context context,Uri uri,int w,int h) {
        if(uri==null||!"rtsp".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null)
            throw new IllegalArgumentException();
        width=w;height=h;
        String id=uri.getHost().toLowerCase(Locale.ROOT)+"\n"+
            (uri.getPort()<0?554:uri.getPort())+"\n"+uri.getEncodedPath()+"\n"+
            uri.getEncodedQuery()+"\n"+w+"x"+h;
        StringBuilder name=new StringBuilder("rear-");
        try{
            for(byte b:MessageDigest.getInstance("SHA-256").digest(id.getBytes(StandardCharsets.UTF_8)))
                name.append(String.format(Locale.ROOT,"%02x",b&255));
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
        for(int i=0;i<2;i++)slots[i]=new File(context.getNoBackupFilesDir(),name+"-"+i+".bin");
    }
    private void writeProfile(DataOutputStream d,Profile p)throws IOException{
        d.writeUTF(p.pose);d.writeInt(p.width);d.writeInt(p.height);
        for(double[] xy:p.measured){d.writeDouble(xy[0]);d.writeDouble(xy[1]);}
        for(double n:p.transverse)d.writeDouble(n);
    }
    private Profile readProfile(DataInputStream d)throws IOException{
        String pose=d.readUTF();int w=d.readInt(),h=d.readInt();
        if(w!=width||h!=height)throw new IOException();
        double[][] points=new double[3][2];double[] sides=new double[6];
        for(double[] xy:points){xy[0]=d.readDouble();xy[1]=d.readDouble();}
        for(int i=0;i<6;i++)sides[i]=d.readDouble();
        return new Profile("rear",pose,w,h,points,sides);
    }
    private static final class Entry {
        final int slot;
        final long revision;
        final Profile current,previous;
        Entry(int slot,long revision,Profile current,Profile previous){
            this.slot=slot;this.revision=revision;this.current=current;this.previous=previous;
        }
    }
    private Entry read(int index){
        try{
            File f=slots[index];
            long size=f.length();
            if(size<24||size>4096)return null;
            byte[] bytes=new byte[(int)size];
            try(DataInputStream source=new DataInputStream(new FileInputStream(f))){source.readFully(bytes);}
            CRC32 crc=new CRC32();crc.update(bytes,0,bytes.length-8);
            DataInputStream d=new DataInputStream(new ByteArrayInputStream(bytes));
            if(d.readInt()!=0x52444332)return null;
            long revision=d.readLong();
            if(revision<=0)return null;
            Profile p=readProfile(d),old=d.readBoolean()?readProfile(d):null;
            if(crc.getValue()!=d.readLong()||d.available()!=0)return null;
            return new Entry(index,revision,p,old);
        }catch(IOException|RuntimeException unavailable){return null;}
    }
    private Entry load(){
        Entry a=read(0),b=read(1);
        return a==null || b!=null&&b.revision>a.revision ? b:a;
    }
    Profile current(){Entry e=load();return e==null?null:e.current;}
    Profile previous(){Entry e=load();return e==null?null:e.previous;}
    // Write only the inactive slot. A partial write never modifies the last committed record.
    boolean commit(Profile p){
        if(p==null||p.transverse==null||!p.fits(width,height))return false;
        try{
            Entry prior=load();
            int next=prior==null?0:1-prior.slot;
            long revision=prior==null?1:Math.addExact(prior.revision,1);
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();
            DataOutputStream d=new DataOutputStream(buffer);
            d.writeInt(0x52444332);d.writeLong(revision);writeProfile(d,p);
            d.writeBoolean(prior!=null);
            if(prior!=null)writeProfile(d,prior.current);
            CRC32 crc=new CRC32();crc.update(buffer.toByteArray());d.writeLong(crc.getValue());
            try(FileOutputStream stream=new FileOutputStream(slots[next])){
                stream.write(buffer.toByteArray());stream.flush();stream.getFD().sync();
            }
            Entry verified=read(next);
            return verified!=null&&verified.revision==revision&&verified.current.pose.equals(p.pose);
        }catch(IOException|RuntimeException failure){return false;}
    }
}
