package com.whatsapp;
import android.content.*;import android.database.Cursor;import android.net.Uri;import android.os.ParcelFileDescriptor;import java.io.*;
// بديل للتجربة بس: بيشارك ملف فويس زي ما الواتساب بيعمل
public class P1 extends ContentProvider{
 public boolean onCreate(){return true;}
 public ParcelFileDescriptor openFile(Uri u,String m)throws FileNotFoundException{return ParcelFileDescriptor.open(new File("/data/local/tmp/w4.ogg"),ParcelFileDescriptor.MODE_READ_ONLY);}
 public String getType(Uri u){return "audio/ogg";}
 public Cursor query(Uri u,String[] a,String b,String[] c,String d){return null;}
 public Uri insert(Uri u,ContentValues v){return null;}
 public int delete(Uri u,String a,String[] b){return 0;}
 public int update(Uri u,ContentValues v,String a,String[] b){return 0;}}
