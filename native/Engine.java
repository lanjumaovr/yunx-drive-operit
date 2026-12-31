// SPDX-License-Identifier: AGPL-3.0-only
// 2026-12-31: Operit-specific downloader; upstream planning references are in NOTICE.md.
package app.operit.yunx.v1;

import java.io.*;
import android.content.Context;
import java.net.*;
import java.nio.channels.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;

/** Local file locks coordinate sandbox invocations without a daemon. No URL or account data on disk. */
public final class Engine implements Runnable {
    private static final int MIB=1048576;
    private static final Pattern RANGE=Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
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
    private String tag="";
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
                if(!source.equals(p.getProperty("source"))||!clean(name).equals(p.getProperty("name"))||!part.exists()||!"1".equals(p.getProperty("resume"))||"done".equals(p.getProperty("state")))throw new Rejected("RESUME");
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
    public static String status(String path,String id){
        File root=new File(path,"downloads");List<String> rows=new ArrayList<>();
        File[] dirs=id.isEmpty()?root.listFiles():new File[]{new File(root,id)};
        if(dirs==null)return "";
        for(File d:dirs)try{
            if(!d.getName().matches("[a-f0-9]{16}")||!d.getParentFile().equals(root))continue;
            Properties v=load(d);String state=v.getProperty("state");
            if((state.equals("running")||state.equals("queued"))&&!recent(v)){
                try(Lease r=lock(new File(d,"lock"))){if(r!=null){v=load(d);state=v.getProperty("state");if(state.equals("running")||state.equals("queued"))state="interrupted";}}
            }
            StringBuilder b=new StringBuilder(v.getProperty("time")).append('\t').append(d.getName()).append('\t').append(state);
            for(String key:new String[]{"name","source","bytes","total","bps","requested","parts","workers","active","resume","error","reused","output"})b.append('\t').append(v.getProperty(key,"").replaceAll("[\\t\\r\\n]","_"));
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
    private HttpURLConnection open(String range)throws IOException {
        URL u=url;
        for(int n=0;n<6;n++){
            check(u,true);HttpURLConnection c=(HttpURLConnection)u.openConnection();
            try {
                c.setConnectTimeout(13000);c.setReadTimeout(22000);c.setInstanceFollowRedirects(false);c.setUseCaches(false);
                c.setRequestProperty("Accept-Encoding","identity");
                if(!ref.isEmpty())c.setRequestProperty("Referer",ref);
                if(range!=null)c.setRequestProperty("Range","bytes="+range);
                if(!tag.isEmpty()&&ranged)c.setRequestProperty("If-Match",tag);
                int code=c.getResponseCode();
                if(code==301||code==302||code==303||code==307||code==308){String loc=c.getHeaderField("Location");if(loc==null)throw new Rejected("REDIRECT");u=new URL(u,loc);c.disconnect();continue;}
                if(code>=500&&code<=599)throw new IOException();
                if(code!=200&&code!=206)throw new Rejected("HTTP_"+code);
                String ct=String.valueOf(c.getContentType()).toLowerCase(Locale.ROOT);
                if(ct.contains("text/html")||ct.contains("application/xhtml")||(ct.contains("application/json")&&!p.getProperty("name").endsWith(".json")))throw new Rejected("NOT_FILE");
                String ce=c.getContentEncoding();if(ce!=null&&!ce.equalsIgnoreCase("identity"))throw new Rejected("ENCODING");
                return c;
            }catch(IOException|RuntimeException e){c.disconnect();throw e;}
        }throw new Rejected("REDIRECT");
    }
    private long rangeLength(HttpURLConnection c,long first,long end)throws IOException {
        Matcher m=RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
        if(c.getResponseCode()!=206||!m.matches()||Long.parseLong(m.group(1))!=first||Long.parseLong(m.group(2))!=end)throw new Rejected("RANGE");
        return Long.parseLong(m.group(3));
    }
    // YunX DownloadManager.chunkCountFor (CYQawa, 2026): work queue, not thread count.
    private static int chunks(long length,int threads){
        int base=length<5L*MIB?1:length<50L*MIB?8:length<500L*MIB?32:64;
        return (int)Math.min(512,Math.min(Math.max(1,length/(MIB/4)),Math.max(base,threads*8)));
    }
    private long saved(int i,long length)throws IOException {
        if("1".equals(p.getProperty("ok."+i)))return length;
        long n=Long.parseLong(p.getProperty("pos."+i,"0"));
        if(n<0||n>length)throw new Rejected("RESUME");
        return n;
    }
    private void restoreProgress()throws IOException {
        int count=Integer.parseInt(p.getProperty("parts","0"));
        long length=Long.parseLong(p.getProperty("total","0"));
        if(count<1||count>512||length<=0||length!=part.length())throw new Rejected("RESUME");
        for(int i=0;i<count;i++)received.addAndGet(saved(i,length*(i+1)/count-length*i/count));
        lastBytes=received.get();
        p.setProperty("reused",Long.toString(lastBytes));
    }
    private void plan()throws IOException {
        HttpURLConnection c=open("0-0");
        try {
            ranged=c.getResponseCode()==206;
            total=ranged?rangeLength(c,0,0):c.getContentLengthLong();
            String t=c.getHeaderField("ETag");if(t!=null&&t.matches("\"[!-~]{1,200}\""))tag=t;
            if(!ranged)tag="";
        }finally{c.disconnect();}
        if(total==0||total>root.getUsableSpace()+(part.isFile()?part.length():0)-8L*MIB)throw new Rejected(total==0?"EMPTY":"SPACE");
        boolean resume=p.containsKey("parts");
        if(resume){
            if(!ranged||tag.isEmpty()||!tag.equals(p.getProperty("etag"))||!Long.toString(total).equals(p.getProperty("total"))||part.length()!=total||!url.getHost().equalsIgnoreCase(p.getProperty("host")))throw new Rejected("CHANGED");
            parts=Integer.parseInt(p.getProperty("parts"));if(parts<1||parts>512)throw new Rejected("RESUME");
        }else{
            parts=ranged?chunks(total,requested):1;
            p.setProperty("etag",tag);p.setProperty("host",url.getHost());p.setProperty("total",""+total);p.setProperty("parts",""+parts);
            p.setProperty("resume",ranged&&!tag.isEmpty()?"1":"0");
            try(RandomAccessFile f=new RandomAccessFile(part,"rw")){if(total>0)f.setLength(total);}
        }
    }
    private boolean stopping(){return failure.get()!=null||stop.exists()||Thread.currentThread().isInterrupted();}
    private void throttle(int count)throws InterruptedException{
        if(limit<=0)return;
        long wait;
        synchronized(this){long now=System.nanoTime();next=Math.max(now,next)+1000000000L*count/limit;wait=next;}
        while(!stopping()&&wait>System.nanoTime())Thread.sleep(Math.max(1,Math.min(200,(wait-System.nanoTime())/1000000)));
    }
    private void piece(int i,long begin,long end)throws Exception {
        final long length=total<0?-1:end-begin+1;
        active.incrementAndGet();
        try(RandomAccessFile out=new RandomAccessFile(part,"rw")){
            byte[] buf=new byte[(int)(limit>0?Math.max(1024,Math.min(65536,limit/8)):65536)];
            for(int attempt=0;!stopping();attempt++){
                long count=0;HttpURLConnection c=null;
                try {
                    c=open(ranged?begin+"-"+end:null);
                    if(ranged&&rangeLength(c,begin,end)!=total)throw new Rejected("RANGE");
                    if(!ranged&&c.getResponseCode()!=200)throw new Rejected("RANGE");
                    if(ranged&&!tag.isEmpty()&&!tag.equals(c.getHeaderField("ETag")))throw new Rejected("CHANGED");
                    if(!ranged)out.setLength(0);out.seek(begin);
                    try(InputStream in=c.getInputStream()){
                        int n;while(!stopping()&&(n=in.read(buf))!=-1){
                            if(length>=0&&count+n>length)throw new Rejected("RANGE");
                            if(length<0&&dir.getUsableSpace()<8L*MIB+n)throw new Rejected("SPACE");
                            throttle(n);if(stopping())break;
                            out.write(buf,0,n);count+=n;received.addAndGet(n);
                        }
                    }
                    if(stopping()){
                        // A manual pause must preserve even an unfinished first range.
                        if(count>0&&ranged&&!tag.isEmpty()){
                            out.getFD().sync();
                            long previous=Long.parseLong(p.getProperty("pos."+i,"0"));
                            p.setProperty("pos."+i,Long.toString(previous+count));
                        }
                        return;
                    }
                    if(count==0||(length>=0&&count!=length))throw new EOFException();
                    out.getFD().sync();p.setProperty("ok."+i,"1");update("running");return;
                }catch(Rejected denied){throw denied;}catch(IOException ex){
                    received.addAndGet(-count);if(attempt>=retries)throw ex;
                    Thread.sleep(350L*(attempt+1));
                }finally{if(c!=null)c.disconnect();}
            }
        }finally{active.decrementAndGet();}
    }
    private static String reason(Throwable e){return e instanceof Rejected?e.getMessage():e instanceof SocketTimeoutException?"TIMEOUT":"IO";}
    private void transfer()throws Exception {
        int workers=Math.min(Math.min(parts,requested),Math.min(64,96/slots));
        p.setProperty("workers",String.valueOf(workers));
        ExecutorService pool=Executors.newFixedThreadPool(workers);
        try {
            for(int n=0;n<parts;n++){
                final int i=n;final long begin=total>0?total*i/parts:0,end=total>0?total*(i+1)/parts-1:-1;
                final long offset=ranged?saved(i,end-begin+1):0;
                if(ranged&&offset==end-begin+1)continue;
                pool.execute(()->{if(!stopping())try{piece(i,begin+offset,end);}catch(Throwable e){failure.compareAndSet(null,reason(e));}});
            }
        }finally{
            pool.shutdown();
            while(!pool.awaitTermination(650,TimeUnit.MILLISECONDS))try{update("running");}catch(IOException e){failure.compareAndSet(null,"IO");}
        }
        if(failure.get()!=null)throw new Rejected(failure.get());
        if(stopping())return;
        if(total<0){total=received.get();p.setProperty("total",String.valueOf(total));}
        if(total<=0||received.get()!=total||part.length()!=total)throw new Rejected("SIZE");
        // Incomplete data stays in the job directory. A publication failure retains it for retry.
        final String output;
        try { output=Downloads.file(context,part,clean(p.getProperty("name"))); }
        catch(IOException e){throw new Rejected("SAVE");}
        p.setProperty("output",output);p.setProperty("resume","0");update("done");
        part.delete();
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
            if(stopping()&&!"done".equals(p.getProperty("state")))update("paused");
        }catch(Throwable e){try{p.setProperty("error",reason(e));update(stop.exists()?"paused":"failed");}catch(Exception ignored){}}
        finally{try{if(slot!=null)slot.close();}catch(Exception ignored){}try{owner.close();}catch(Exception ignored){}}
    }
}
