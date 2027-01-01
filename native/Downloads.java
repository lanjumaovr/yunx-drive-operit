// SPDX-License-Identifier: AGPL-3.0-only
// v1.3: publish completed output to Android Downloads without overwriting existing files.
package app.operit.yunx.v1;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.util.Locale;

public final class Downloads {
    // v1.3.5: the Engine workspace (/sdcard) and system Downloads use primary shared storage.
    static long sharedUsableSpace(){return Environment.getExternalStorageDirectory().getUsableSpace();}

    // Copy a verified completed file; keep the source intact until the engine commits completion.
    static String file(Context c,File source,String name) throws IOException {
        try(InputStream in=new FileInputStream(source)){return publish(c,in,source.length(),name);}
    }
    // Archives enter the same system directory. The caller supplies only encrypted bytes.
    public static String encrypted(Context c,byte[] data,String name) throws IOException {
        return publish(c,new ByteArrayInputStream(data),data.length,name);
    }
    // MediaStore allocates collision-safe names and hides incomplete items on Android 10+.
    private static String publish(Context c,InputStream in,long expected,String name)throws IOException {
        if(android.os.Build.VERSION.SDK_INT<29)return legacy(in,expected,name);
        ContentResolver r=c.getContentResolver(); Uri item=null; boolean saved=false;
        try {
            String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
            String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            ContentValues v=new ContentValues(); v.put("_display_name",name);v.put("mime_type",mime==null?"application/octet-stream":mime);
            v.put("relative_path",Environment.DIRECTORY_DOWNLOADS+"/");v.put("is_pending",1);
            item=r.insert(Uri.parse("content://media/external_primary/downloads"),v); if(item==null)throw new IOException();
            try(OutputStream out=r.openOutputStream(item,"w")){copy(in,out,expected);}
            ContentValues done=new ContentValues();done.put("is_pending",0);if(r.update(item,done,null,null)!=1)throw new IOException();
            saved=true;
            // Report the actual path chosen by MediaStore; the content URI is a usable fallback.
            try(Cursor cur=r.query(item,new String[]{"relative_path","_display_name"},null,null,null)){
                if(cur!=null&&cur.moveToFirst()){
                    String folder=cur.getString(0),actual=cur.getString(1);
                    if((Environment.DIRECTORY_DOWNLOADS+"/").equals(folder)&&actual!=null&&!actual.contains("/")&&!actual.contains("\\"))
                        return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),actual).getAbsolutePath();
                }
            } catch(RuntimeException ignored){}
            return item.toString();
        } catch(RuntimeException e){throw new IOException(e);} finally {if(item!=null&&!saved)try{r.delete(item,null,null);}catch(RuntimeException ignored){}}
    }
    // Older devices: stage in the destination folder, then rename onto an exclusively reserved name.
    private static String legacy(InputStream in,long expected,String name)throws IOException {
        File base=Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if(!base.isDirectory()&&!base.mkdirs())throw new IOException();
        File tmp=File.createTempFile(".yunx-",".part",base),dest=null;boolean moved=false;
        try{
            try(FileOutputStream out=new FileOutputStream(tmp)){copy(in,out,expected);out.getFD().sync();}
            int dot=name.lastIndexOf('.');if(dot<1)dot=name.length();
            for(int i=0;i<1000;i++){
                File candidate=new File(base,i==0?name:name.substring(0,dot)+" ("+i+")"+name.substring(dot));
                if(candidate.createNewFile()){dest=candidate;break;}
            }
            if(dest==null||!tmp.renameTo(dest))throw new IOException();moved=true;return dest.getAbsolutePath();
        }finally{tmp.delete();if(!moved&&dest!=null)dest.delete();}
    }
    // Verify byte count before the destination becomes visible.
    private static void copy(InputStream in,OutputStream out,long expected)throws IOException {
        if(out==null)throw new IOException();byte[] b=new byte[128*1024];long count=0;int n;
        while((n=in.read(b))!=-1){count+=n;if(count>expected)throw new IOException();out.write(b,0,n);}
        if(count!=expected)throw new IOException();out.flush();
    }
}