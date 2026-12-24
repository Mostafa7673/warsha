package com.mostafa.warsha;
import java.io.*;import java.nio.*;import java.nio.file.*;
public class T{public static void main(String[] a)throws Exception{VoiceCore v=new VoiceCore(new File("model"));
 for(String f:a){ShortBuffer s=ByteBuffer.wrap(Files.readAllBytes(Paths.get(f))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();float[] x=new float[s.remaining()];for(int i=0;i<x.length;i++)x[i]=s.get(i)/32768f;
 long t=System.nanoTime();x=VoiceCore.resample(x,48000);long t1=System.nanoTime();
 if(f.contains("n2")){float[][] m=VoiceCore.features(x);DataOutputStream d=new DataOutputStream(new BufferedOutputStream(new FileOutputStream("mel.bin")));d.writeInt(m[0].length);for(float[] r:m)for(float q:r)d.writeFloat(q);d.close();DataOutputStream e=new DataOutputStream(new BufferedOutputStream(new FileOutputStream("x.bin")));for(float q:x)e.writeFloat(q);e.close();}
 String r=v.transcribe(x);System.out.println(new File(f).getName()+" "+x.length/16000+"s resample "+(t1-t)/1000000+"ms total "+(System.nanoTime()-t)/1000000+"ms\n  "+r);}
 for(String l:Files.readAllLines(Paths.get("/proc/self/status")))if(l.startsWith("VmHWM"))System.out.println(l);}}
