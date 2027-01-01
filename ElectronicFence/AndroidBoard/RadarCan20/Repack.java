import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public class Repack {
    static boolean signature(String name) {
        return name.equals("META-INF/MANIFEST.MF") || name.matches("META-INF/[^/]+[.](SF|RSA|DSA|EC)");
    }
    static void copy(ZipFile original, Path newCode) throws IOException {
        try (ZipOutputStream out=new ZipOutputStream(Files.newOutputStream(Path.of("unsigned.apk")))) {
            for (ZipEntry e: Collections.list(original.entries())) {
                String key=e.getName();
                if(signature(key)) continue;
                ZipEntry dst=new ZipEntry(key);
                dst.setTime(e.getTime());
                byte[] bytes=key.equals("classes3.dex")?Files.readAllBytes(newCode):original.getInputStream(e).readAllBytes();
                dst.setMethod(e.getMethod());
                if (e.getMethod()==ZipEntry.STORED) {
                    CRC32 crc=new CRC32();
                    crc.update(bytes);
                    dst.setSize(bytes.length);
                    dst.setCompressedSize(bytes.length);
                    dst.setCrc(crc.getValue());
                }
                out.putNextEntry(dst);
                out.write(bytes);
                out.closeEntry();
            }
        }
    }
    static void verify(ZipFile original, Path newCode, ZipFile result) throws IOException {
        Set<String> remaining=new HashSet<>();
        for(ZipEntry e:Collections.list(result.entries()))
            if(!signature(e.getName()) && !remaining.add(e.getName())) throw new IOException("Duplicate "+e.getName());
        int count=0;
        for(ZipEntry e:Collections.list(original.entries())) {
            String key=e.getName();
            if(signature(key)) continue;
            byte[] expected=key.equals("classes3.dex")?Files.readAllBytes(newCode):original.getInputStream(e).readAllBytes();
            if(!remaining.remove(key) || !Arrays.equals(expected,result.getInputStream(result.getEntry(key)).readAllBytes()))
                throw new IOException("Unexpected change "+key);
            count++;
        }
        if(!remaining.isEmpty()) throw new IOException("Extra payload");
        System.out.println("PASS: "+(count-1)+" unchanged entries plus verified classes3.dex");
    }
    public static void main(String[] args) throws IOException {
        try(ZipFile input=new ZipFile("original.apk")) {
            if(args.length==0) copy(input,Path.of("classes3.dex"));
            else try(ZipFile apk=new ZipFile(args[0])){verify(input,Path.of("classes3.dex"),apk);}
        }
    }
}
