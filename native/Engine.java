// SPDX-License-Identifier: AGPL-3.0-only
// 2026-12-31: Operit-specific downloader; upstream planning references are in NOTICE.md.
// v1.3.4: pin the effective resource and validator before accepting any range bytes.
// v1.3.5: budget for publication as well as the temp file; reclaim non-resumable data.
package app.operit.yunx.v1;

import java.io.*;
import android.content.Context;
import java.net.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;

/** Local file locks coordinate invocations. Full URLs and account data stay off disk. */
public final class Engine implements Runnable {
    private static final int MIB=1048576;
    private static final long SPACE_RESERVE=8L*MIB;
    private static final Pattern RANGE=Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private static final Pattern STRONG_TAG=Pattern.compile("\"[!#-~]{1,200}\"");
    private static final String CHECKPOINT="2";
    private final File root,dir,part,stop;
    private final Context context;
    private final String id,source,ref;
    private final URL url;
    private final int requested,slots,retries;
    private final long limit;
    private final Properties p;
    private final AtomicLong received=new AtomicLong();
    private final AtomicInteger active=new AtomicInteger();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private Lease owner,slot;
    private volatile long total=-1;
    private long tick,lastBytes,rate,next;
    // A range plan pins the effective URI and strong ETag. An unconditional 200 can be consumed as-is.
    private URL target;
    private String tag="",targetDigest="";
    private HttpURLConnection whole;
    private int parts=1;
    private boolean ranged=false;
    private static class Rejected extends IOException {Rejected(String why){super(why);}}
    private static File folder(File root,String id) throws IOException {
        if(!id.matches("[a-f0-9]{16}")) throw new Rejected("ID");
        return new File(root,id);
    }
    private static String clean(String name){
        String n=name.replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|\\u202a-\\u202e\\u2066-\\u2069]","_").trim().replaceFirst("^[. ]+","");
        if(n.isEmpty())n="file.bin";
        return n.length()>75?n.substring(0,51)+"_"+n.substring(n.length()-22):n;
    }
    private static class Lease implements Closeable {
        final RandomAccessFile file;final FileLock token;
        Lease(RandomAccessFile r,FileLock t){file=r;token=t;}
        public void close()throws IOException{try{token.release();}finally{file.close();}}
    }
    private static boolean recent(Properties props){return System.currentTimeMillis()-Long.parseLong(props.getProperty("time","0"))<120000;}
    private static Lease lock(File f) throws IOException {
        RandomAccessFile r=new RandomAccessFile(f,"rw");
        try { FileLock t=r.getChannel().tryLock();if(t!=null)return new Lease(r,t); }
        catch(OverlappingFileLockException busy){} catch(IOException e){r.close();throw e;}
        r.close();return null;
    }
    private static Properties load(File d) throws IOException {
        Properties v=new Properties();
        try(InputStream in=new FileInputStream(new File(d,"state"))){v.load(in);} return v;
    }
    private Engine(Context context,String path,String input,String name,String from,String referer,int threads,int jobs,int retry,int kib,String resume) throws IOException {
        this.context=context.getApplicationContext();
        root=new File(path,"downloads");if(!root.isDirectory()&&!root.mkdirs())throw new IOException();
        url=new URL(input); check(url,false); source=from;ref=referer;
        if(threads<1||threads>512||jobs<1||jobs>8||retry<0||retry>10||kib<0||kib>1048576||!from.matches("[a-z0-9]{1,12}"))throw new Rejected("CONFIG");
        requested=threads;slots=jobs;retries=retry;limit=kib*1024L;
        id=resume.isEmpty()?UUID.randomUUID().toString().replace("-","").substring(0,16):resume;
        dir=folder(root,id);part=new File(dir,".part");stop=new File(dir,"pause");
        if(resume.isEmpty()&&!dir.mkdir())throw new IOException();
        owner=lock(new File(dir,"lock"));if(owner==null)throw new Rejected("BUSY");
        try {
            if(!resume.isEmpty()) {
                p=load(dir);
                if(recent(p)&&("running".equals(p.getProperty("state"))||"queued".equals(p.getProperty("state"))))throw new Rejected("BUSY");
                if(!source.equals(p.getProperty("source"))||!clean(name).equals(p.getProperty("name"))||!part.isFile()||!canResume(p)||"done".equals(p.getProperty("state")))throw new Rejected("RESUME");
                restoreProgress();
                if(stop.exists()&&!stop.delete())throw new IOException();
            } else {p=new Properties();p.setProperty("name",clean(name));p.setProperty("source",source);}
            p.setProperty("requested",""+threads);p.setProperty("workers","0");p.setProperty("error","");
            update("queued");
        } catch(IOException|RuntimeException e){owner.close();throw e;}
    }
    public static String start(Context context,String root,String url,String name,String source,String ref,int threads,int jobs,int retry,int limit,String resume){
        try {
            Engine job=new Engine(context,root,url,name,source,ref,threads,jobs,retry,limit,resume);
            Thread t=new Thread(job,"yunx-"+job.id);t.setDaemon(true);t.start();return job.id;
        }catch(Rejected e){return "!"+e.getMessage();}catch(Exception e){return "!START";}
    }
    private synchronized void update(String state) throws IOException {
        long now=System.currentTimeMillis(),bytes=received.get();
        if(tick!=0&&now-tick>=500){rate=Math.max(0,(bytes-lastBytes)*1000/(now-tick));lastBytes=bytes;tick=now;}
        if(tick==0)tick=now;
        p.setProperty("state",state);p.setProperty("active",""+active.get());p.setProperty("bps",state.equals("running")?""+rate:"0");
        p.setProperty("bytes",""+bytes);p.setProperty("time",""+now);
        File tmp=new File(dir,"state.tmp");
        try(OutputStream out=new FileOutputStream(tmp)){p.store(out,null);}
        if(!tmp.renameTo(new File(dir,"state")))throw new IOException();
    }
    public static String pause(String path,String id){
        try{File d=folder(new File(path,"downloads"),id);String s=load(d).getProperty("state");
            if(!s.equals("running")&&!s.equals("queued"))return "inactive";
            new File(d,"pause").createNewFile();return "requested";
        }catch(Exception e){return "not_found";}
    }
    // Older checkpoints never bound the saved bytes to the effective URI.
    private static boolean canResume(Properties props){return CHECKPOINT.equals(props.getProperty("checkpoint"))&&"1".equals(props.getProperty("resume"));}
    // Identify tasks that can still have a writer, including those waiting for a slot.
    private static boolean mayWrite(String state){return "running".equals(state)||"queued".equals(state);}
    // Remove only this task's .part file, never any published file or neighboring task.
    private static boolean discardPart(File tmp){return !tmp.exists()||tmp.delete();}
    public static String status(String path,String id){
        File root=new File(path,"downloads");List<String> rows=new ArrayList<>();
        File[] dirs=id.isEmpty()?root.listFiles():new File[]{new File(root,id)};
        if(dirs==null)return "";
        for(File d:dirs)try{
            if(!d.getName().matches("[a-f0-9]{16}")||!d.getParentFile().equals(root))continue;
            Properties v=load(d);String state=v.getProperty("state");
            File tmp=new File(d,".part");
            if(mayWrite(state)?!recent(v):!canResume(v)&&tmp.isFile()){
                // Reclaim leftovers from a dead worker or an older version only under its task lock.
                try(Lease r=lock(new File(d,"lock"))){
                    if(r!=null){
                        v=load(d);state=v.getProperty("state");
                        if(mayWrite(state)&&!recent(v))state="interrupted";
                        if(!mayWrite(state)&&!canResume(v))discardPart(tmp);
                    }
                }
            }
            StringBuilder b=new StringBuilder(v.getProperty("time")).append('\t').append(d.getName()).append('\t').append(state);
            for(String key:new String[]{"name","source","bytes","total","bps","requested","parts","workers","active","resume","error","reused","output"}){
                String value="resume".equals(key)?(canResume(v)?"1":"0"):v.getProperty(key,"");
                if("error".equals(key)&&"CLEANUP".equals(value)&&!tmp.exists())value="";
                b.append('\t').append(value.replaceAll("[\\t\\r\\n]","_"));
            }
            rows.add(b.toString());
        }catch(Exception ignore){}
        Collections.sort(rows,Collections.reverseOrder());StringBuilder text=new StringBuilder();
        for(int i=0;i<Math.min(30,rows.size());i++) text.append(rows.get(i)).append('\n');return text.toString();
    }
    private static void check(URL u,boolean dns)throws IOException {
        String h=u.getHost();
        if(!u.getProtocol().equals("https")||u.getUserInfo()!=null||(u.getPort()!=-1&&u.getPort()!=443)||!h.matches("(?i)[a-z0-9.-]+\\.[a-z]{2,63}")||u.toString().contains("\\"))throw new Rejected("HTTPS");
        if(dns)for(InetAddress a:InetAddress.getAllByName(h)){
            byte[] ip=a.getAddress();int b=ip[0]&255;
            if(a.isAnyLocalAddress()||a.isLinkLocalAddress()||a.isLoopbackAddress()||a.isSiteLocalAddress()||a.isMulticastAddress()||
              (ip.length==16&&(b&254)==252)||(ip.length==4&&(b==0||b>=224||(b==100&&(ip[1]&192)==64))))throw new Rejected("HTTPS");
        }
    }
    // Resolve redirects for a probe or whole GET, never for a request bound to a representation.
    private HttpURLConnection open(URL start,String range,String match)throws IOException {
        URL u=start;
        for(int n=0;n<6;n++){
            check(u,true);HttpURLConnection c=(HttpURLConnection)u.openConnection();
            try {
                c.setConnectTimeout(13000);c.setReadTimeout(22000);c.setInstanceFollowRedirects(false);c.setUseCaches(false);
                c.setRequestProperty("Accept-Encoding","identity");
                if(!ref.isEmpty())c.setRequestProperty("Referer",ref);
                if(range!=null)c.setRequestProperty("Range","bytes="+range);
                if(match!=null)c.setRequestProperty("If-Match",match);
                int code=c.getResponseCode();
                if(code==301||code==302||code==303||code==307||code==308){
                    if(match!=null)throw new Rejected("CHANGED");
                    String loc=header(c,"Location","REDIRECT");if(loc==null)throw new Rejected("REDIRECT");
                    u=new URL(u,loc);c.disconnect();continue;
                }
                if(code>=500&&code<=599)throw new IOException();
                if(code!=200&&code!=206)throw new Rejected("HTTP_"+code);
                String ct=String.valueOf(c.getContentType()).toLowerCase(Locale.ROOT);
                if(ct.contains("text/html")||ct.contains("application/xhtml")||(ct.contains("application/json")&&!p.getProperty("name").endsWith(".json")))throw new Rejected("NOT_FILE");
                String ce=header(c,"Content-Encoding","ENCODING");if(ce!=null&&!ce.equalsIgnoreCase("identity"))throw new Rejected("ENCODING");
                return c;
            }catch(IOException|RuntimeException e){c.disconnect();throw e;}
        }throw new Rejected("REDIRECT");
    }
    // A validator or byte-count header must be unambiguous, even across repeated header lines.
    private static String header(HttpURLConnection c,String name,String error)throws Rejected {
        String value=null;
        for(Map.Entry<String,List<String>> entry:c.getHeaderFields().entrySet()){
            if(!name.equalsIgnoreCase(entry.getKey()))continue;
            List<String> values=entry.getValue();
            if(value!=null||values==null||values.size()!=1||values.get(0)==null)throw new Rejected(error);
            value=values.get(0).trim();
        }
        return value;
    }
    private static String strongTag(HttpURLConnection c){
        try{
            String value=header(c,"ETag","CHANGED");
            return value!=null&&STRONG_TAG.matcher(value).matches()?value:"";
        }catch(Rejected ambiguous){return "";}
    }
    // Compare the effective URI on resume without persisting a signed path or query string.
    private static String targetKey(URL u){
        String path=u.getPath().isEmpty()?"/":u.getPath();
        String uri="https://"+u.getHost().toLowerCase(Locale.ROOT)+path+(u.getQuery()==null?"":"?"+u.getQuery());
        try{
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(uri.getBytes(StandardCharsets.UTF_8));
            StringBuilder key=new StringBuilder(64);
            for(byte b:digest)key.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
            return key.toString();
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static long contentLength(HttpURLConnection c,String error)throws Rejected {
        String value=header(c,"Content-Length",error);
        if(value==null)return -1;
        try{if(value.matches("[0-9]+"))return Long.parseLong(value);}catch(NumberFormatException ignored){}
        throw new Rejected(error);
    }
    private static long rangeLength(HttpURLConnection c,long first,long end)throws IOException {
        Matcher m=RANGE.matcher(String.valueOf(header(c,"Content-Range","RANGE")));
        if(c.getResponseCode()!=206||!m.matches())throw new Rejected("RANGE");
        try{
            long total=Long.parseLong(m.group(3)), body=contentLength(c,"RANGE");
            if(Long.parseLong(m.group(1))==first&&Long.parseLong(m.group(2))==end&&end<total&&
               (body<0||body==end-first+1))return total;
        }catch(NumberFormatException ignored){}
        throw new Rejected("RANGE");
    }
    private static long wholeLength(HttpURLConnection c)throws IOException {
        if(c.getResponseCode()!=200||header(c,"Content-Range","RANGE")!=null)throw new Rejected("RANGE");
        return contentLength(c,"SIZE");
    }
    // YunX DownloadManager.chunkCountFor (CYQawa, 2026): work queue, not thread count.
    private static int chunks(long length,int threads){
        int base=length<5L*MIB?1:length<50L*MIB?8:length<500L*MIB?32:64;
        return (int)Math.min(512,Math.min(Math.max(1,length/(MIB/4)),Math.max(base,threads*8)));
    }
    private static long boundary(long length,int i,int count){return (length/count)*i+(length%count)*i/count;}
    private long saved(int i,long length)throws IOException {
        if("1".equals(p.getProperty("ok."+i)))return length;
        long n=Long.parseLong(p.getProperty("pos."+i,"0"));
        if(n<0||n>length)throw new Rejected("RESUME");
        return n;
    }
    private void restoreProgress()throws IOException {
        int count=Integer.parseInt(p.getProperty("parts","0"));
        long length=Long.parseLong(p.getProperty("total","0"));
        if(count<1||count>512||length<count||length!=part.length())throw new Rejected("RESUME");
        for(int i=0;i<count;i++)received.addAndGet(saved(i,boundary(length,i+1,count)-boundary(length,i,count)));
        lastBytes=received.get();
        p.setProperty("reused",Long.toString(lastBytes));
    }
    // Compare without adding byte counts: an advertised length can be as large as Long.MAX_VALUE.
    private static void requireSpace(long remainingTemp,long output)throws Rejected {
        long usable=Downloads.sharedUsableSpace()-SPACE_RESERVE;
        if(usable<0||remainingTemp>usable||output>usable-remainingTemp)throw new Rejected("SPACE");
    }
    // Leave room for the rest of the download and a complete copy in system Downloads.
    private static void checkSpace(long size,long retained)throws Rejected {
        if(size==0)throw new Rejected("EMPTY");
        if(size>0)requireSpace(size-retained,size);
    }
    // No trustworthy validator: use exactly one complete response and save no checkpoint.
    private void plan()throws IOException {
        boolean resume=p.containsKey("parts");
        HttpURLConnection c=null;
        try{
            try{c=open(url,"0-0",null);}catch(Rejected e){if(!"HTTP_416".equals(e.getMessage()))throw e;}
            URL resolved=null;
            String validator="";
            long size=-1;
            if(c!=null&&c.getResponseCode()==206){
                validator=strongTag(c);
                if(!validator.isEmpty()){size=rangeLength(c,0,0);resolved=c.getURL();}
            }else if(c!=null){size=wholeLength(c);}
            boolean split=resolved!=null;
            String key=split?targetKey(resolved):"";
            if(resume&&(!split||!validator.equals(p.getProperty("etag"))||!key.equals(p.getProperty("target"))||
                !Long.toString(size).equals(p.getProperty("total"))||part.length()!=size))throw new Rejected("CHANGED");
            // setLength() can leave a sparse file: only validated checkpoint bytes count as retained.
            checkSpace(size,resume?received.get():0);
            int count=resume?Integer.parseInt(p.getProperty("parts")):split?chunks(size,requested):1;
            if(split&&!resume)try(RandomAccessFile f=new RandomAccessFile(part,"rw")){f.setLength(size);}
            target=resolved;tag=validator;targetDigest=key;total=size;parts=count;ranged=split;
            if(!resume){
                p.setProperty("checkpoint",CHECKPOINT);p.setProperty("target",key);p.setProperty("etag",tag);
                p.setProperty("host",url.getHost());p.setProperty("total",""+total);p.setProperty("parts",""+parts);
                p.setProperty("resume",split?"1":"0");
            }
            if(c!=null&&c.getResponseCode()==200){whole=c;c=null;}
        }finally{if(c!=null)c.disconnect();}
    }
    private boolean stopping(){return failure.get()!=null||stop.exists()||Thread.currentThread().isInterrupted();}
    private void throttle(int count)throws InterruptedException{
        if(limit<=0)return;
        long wait;
        synchronized(this){long now=System.nanoTime();next=Math.max(now,next)+1000000000L*count/limit;wait=next;}
        while(!stopping()&&wait>System.nanoTime())Thread.sleep(Math.max(1,Math.min(200,(wait-System.nanoTime())/1000000)));
    }
    // Record success only after the verified range bytes have been flushed.
    private synchronized void completeRange(int i)throws IOException {
        String key="ok."+i;
        p.setProperty(key,"1");
        try{update("running");}catch(IOException e){p.remove(key);throw e;}
    }
    // Write a range only after all representation checks, or replace the whole temporary file.
    private void piece(int i,long begin,long end)throws Exception {
        active.incrementAndGet();
        try(RandomAccessFile out=new RandomAccessFile(part,"rw")){
            byte[] buf=new byte[(int)(limit>0?Math.max(1024,Math.min(65536,limit/8)):65536)];
            for(int attempt=0;!stopping();attempt++){
                long count=0;HttpURLConnection c=null;
                try {
                    final long length;
                    if(ranged){
                        c=open(target,begin+"-"+end,tag);
                        if(!tag.equals(strongTag(c))||!targetDigest.equals(targetKey(c.getURL())))throw new Rejected("CHANGED");
                        if(rangeLength(c,begin,end)!=total)throw new Rejected("RANGE");
                        length=end-begin+1;
                    }else{
                        out.setLength(0);
                        c=whole;whole=null;
                        if(c==null)c=open(url,null,null);
                        length=wholeLength(c);checkSpace(length,0);
                        total=length;p.setProperty("total",Long.toString(total));
                    }
                    out.seek(begin);
                    try(InputStream in=c.getInputStream()){
                        int n;while(!stopping()&&(n=in.read(buf))!=-1){
                            if(length>=0&&n>length-count)throw new Rejected(ranged?"RANGE":"SIZE");
                            if(length<0){
                                // Keep room for this write and for a second copy of everything received so far.
                                if(count>Long.MAX_VALUE-n)throw new Rejected("SIZE");
                                requireSpace(n,count+n);
                            }
                            throttle(n);if(stopping())break;
                            out.write(buf,0,n);count+=n;received.addAndGet(n);
                        }
                    }
                    if(stopping()){
                        // If EOF was not checked, leave at least the final byte for the next request.
                        long kept=ranged&&failure.get()==null&&stop.exists()?Math.min(count,length-1):0;
                        if(kept>0){
                            out.getFD().sync();
                            long previous=Long.parseLong(p.getProperty("pos."+i,"0"));
                            p.setProperty("pos."+i,Long.toString(previous+kept));
                        }
                        received.addAndGet(kept-count);
                        return;
                    }
                    if(count==0||(length>=0&&count!=length))throw new EOFException();
                    out.getFD().sync();
                    if(ranged)completeRange(i);
                    return;
                }catch(Rejected denied){received.addAndGet(-count);throw denied;}catch(IOException ex){
                    received.addAndGet(-count);if(attempt>=retries)throw ex;
                    Thread.sleep(350L*(attempt+1));
                }finally{if(c!=null)c.disconnect();}
            }
        }finally{active.decrementAndGet();}
    }
    private static String reason(Throwable e){return e instanceof Rejected?e.getMessage():e instanceof SocketTimeoutException?"TIMEOUT":"IO";}
    private static boolean invalidatesCheckpoint(String error){
        return "CHANGED".equals(error)||"RANGE".equals(error)||"ENCODING".equals(error)||
            "HTTP_412".equals(error)||"HTTP_416".equals(error)||"SIZE".equals(error);
    }
    private void failPiece(Throwable e){
        String error=reason(e);
        // An unsafe response takes precedence over a concurrent worker's ordinary transport error.
        if(invalidatesCheckpoint(error))failure.set(error);else failure.compareAndSet(null,error);
    }
    private void transfer()throws Exception {
        int workers=Math.min(Math.min(parts,requested),Math.min(64,96/slots));
        p.setProperty("workers",String.valueOf(workers));
        ExecutorService pool=Executors.newFixedThreadPool(workers);
        try {
            for(int n=0;n<parts;n++){
                final int i=n;final long begin=ranged?boundary(total,i,parts):0,end=ranged?boundary(total,i+1,parts)-1:-1;
                final long offset=ranged?saved(i,end-begin+1):0;
                if(ranged&&offset==end-begin+1)continue;
                pool.execute(()->{if(!stopping())try{piece(i,begin+offset,end);}catch(Throwable e){failPiece(e);}});
            }
        }finally{
            // Even on interruption, do not release the lease or remove .part while a worker has it open.
            pool.shutdown();
            boolean interrupted=false;
            for(;;){
                try{if(pool.awaitTermination(650,TimeUnit.MILLISECONDS))break;}
                catch(InterruptedException e){interrupted=true;failPiece(e);pool.shutdownNow();}
                try{update("running");}catch(IOException e){failPiece(e);}
            }
            if(interrupted)Thread.currentThread().interrupt();
        }
        if(failure.get()!=null)throw new Rejected(failure.get());
        if(stopping())return;
        if(total<0){total=received.get();p.setProperty("total",String.valueOf(total));}
        if(total<=0||received.get()!=total||part.length()!=total)throw new Rejected("SIZE");
        // Other tasks can consume space after preflight; recheck for the complete system copy.
        requireSpace(0,total);
        // Publish only after every worker has stopped and the assembled length matches.
        final String output;
        try { output=Downloads.file(context,part,clean(p.getProperty("name"))); }
        catch(IOException e){throw new Rejected("SAVE");}
        p.setProperty("output",output);p.setProperty("resume","0");update("done");
        discardPart(part);
    }
    // Pause/fail with only verified checkpoints left on disk. Preserve any original error.
    private void finishIncomplete(String state,String error)throws IOException {
        if(!canResume(p)&&!discardPart(part)&&error.isEmpty())error="CLEANUP";
        p.setProperty("error",error);update(state);
    }
    @Override public void run(){
        try {
            while(slot==null&&!stopping()){
                for(int i=0;i<slots&&slot==null;i++)slot=lock(new File(root,".slot"+i));
                if(slot==null){Thread.sleep(450);if(System.currentTimeMillis()-tick>5000)update("queued");}
            }
            if(!stopping()){
                for(int i=0;;i++)try{plan();break;}catch(Rejected ex){throw ex;}catch(IOException ex){if(i>=retries||stopping())throw ex;Thread.sleep(400L*(i+1));}
                update("running");transfer();
            }
            if(stopping()&&!"done".equals(p.getProperty("state")))finishIncomplete("paused","");
        }catch(Throwable e){
            try{
                String error=reason(e);boolean invalid=invalidatesCheckpoint(error);
                if(invalid){p.setProperty("resume","0");p.setProperty("reused","0");}
                finishIncomplete(!invalid&&stop.exists()?"paused":"failed",error);
            }catch(Exception ignored){}
        }finally{
            if(whole!=null)whole.disconnect();
            try{if(slot!=null)slot.close();}catch(Exception ignored){}try{owner.close();}catch(Exception ignored){}
        }
    }
}