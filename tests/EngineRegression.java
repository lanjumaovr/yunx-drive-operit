// SPDX-License-Identifier: AGPL-3.0-only
package app.operit.yunx.v1;

import android.content.Context;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.*;
import java.util.stream.Stream;

/** Exercises the actual Engine with in-process HTTP responses; no socket or user files. */
public final class EngineRegression {
    private static final String URL="https://fixture.yunx.test/file.bin", TAG="\"same-v1\"";
    private static final int SIZE=1024*1024;
    private static final long RESERVE=8L*SIZE;
    private static final Pattern RANGE=Pattern.compile("bytes=(\\d+)-(\\d+)");
    private static volatile Fixture current;

    /** Respond consistently by byte offset so a corrupt join can still have the correct size. */
    private static final class Fixture {
        final String scenario;
        final AtomicInteger firstRequests=new AtomicInteger(), probes=new AtomicInteger(), full=new AtomicInteger(), ranges=new AtomicInteger(), conditional=new AtomicInteger(), redirected=new AtomicInteger();
        final AtomicInteger bodyReads=new AtomicInteger();
        final CountDownLatch secondRange=new CountDownLatch(1), release=new CountDownLatch(1);
        Fixture(String scenario){this.scenario=scenario;}
    }
    /** A minimal HTTP connection recording the actual production request headers. */
    private static final class Reply extends HttpURLConnection {
        final Fixture f;
        final Map<String,List<String>> headers=new LinkedHashMap<>();
        byte[] body;
        boolean cut;
        Reply(URL u,Fixture f){super(u);this.f=f;}
        @Override public void connect(){}
        @Override public void disconnect(){}
        @Override public boolean usingProxy(){return false;}
        @Override public String getHeaderField(String key){
            return headers.entrySet().stream().filter(e->e.getKey().equalsIgnoreCase(key))
                .map(e->e.getValue().get(0)).findFirst().orElse(null);
        }
        @Override public Map<String,List<String>> getHeaderFields(){return headers;}
        /** Synthetic status, representation headers, and body. */
        private int reply(int code,int n,byte value,String tag,String range){
            responseCode=code;body=new byte[n];Arrays.fill(body,value);
            headers.put("Content-Type",Collections.singletonList("application/octet-stream"));
            headers.put("Content-Length",Collections.singletonList(Integer.toString(n)));
            if(tag!=null)headers.put("ETag",Collections.singletonList(tag));
            if(range!=null)headers.put("Content-Range",Collections.singletonList(range));
            return code;
        }
        @Override public int getResponseCode() throws IOException {
            if(body!=null)return responseCode;
            String path=getURL().getPath(), range=getRequestProperty("Range"), match=getRequestProperty("If-Match");
            String test=f.scenario;
            if(path.equals("/start.bin")){
                f.firstRequests.incrementAndGet();
                headers.put("Location",Collections.singletonList("/file.bin"));return reply(302,0,(byte)0,null,null);
            }
            if(path.equals("/redirected.bin"))f.redirected.incrementAndGet();
            if(range==null){
                int attempt=f.full.incrementAndGet();
                cut=test.equals("retry")&&attempt==1;
                int len=test.equals("retry")&&attempt>1?SIZE+113:SIZE;
                int code=test.equals("bad-full")?206:200;
                return reply(code,len,(byte)(cut?'A':'B'),null,null);
            }
            if(range.equals("bytes=0-0")){
                f.probes.incrementAndGet();
                if(test.equals("huge")){
                    int code=reply(200,0,(byte)0,null,null);
                    headers.put("Content-Length",Collections.singletonList(Long.toString(Long.MAX_VALUE)));return code;
                }
                if(Set.of("not-range","pause-whole","unknown-space","unknown-ok","publish-space").contains(test)){
                    f.full.incrementAndGet();int code=reply(200,SIZE,(byte)'B',null,null);
                    if(test.startsWith("unknown-"))headers.remove("Content-Length");
                    return code;
                }
                if(test.equals("refuse-probe"))return reply(416,0,(byte)0,null,null);
                String tag=test.equals("missing")||test.equals("retry")||test.equals("bad-full")?null:test.equals("weak")?"W/"+TAG:test.equals("list-tag")?"\"a\", \"b\"":TAG;
                int code=reply(206,1,(byte)'A',tag,"bytes 0-0/"+SIZE);
                headers.put("Last-Modified",Collections.singletonList("Fri, 01 Jan 2021 00:00:00 GMT"));
                if(test.equals("duplicate"))headers.put("ETag",Arrays.asList(TAG,"\"same-v2\""));
                return code;
            }
            f.ranges.incrementAndGet();
            if(TAG.equals(match))f.conditional.incrementAndGet();
            if(test.equals("redirect")&&!path.equals("/redirected.bin")){
                headers.put("Location",Collections.singletonList("/redirected.bin"));return reply(302,0,(byte)0,null,null);
            }
            Matcher m=RANGE.matcher(range);check(m.matches(),"unexpected request range");
            int from=Integer.parseInt(m.group(1)),to=Integer.parseInt(m.group(2));
            if(test.equals("precondition"))return reply(412,0,(byte)0,null,null);
            if(test.equals("ignore-range"))return reply(200,SIZE,(byte)'B',TAG,null);
            if(test.equals("pause")&&from>0){
                f.secondRange.countDown();
                try{check(f.release.await(5,TimeUnit.SECONDS),"pause gate timed out");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
            }
            String tag=(test.equals("changed")||(test.equals("late-change")&&from>0))?"\"same-v2\"":test.equals("untagged-part")?null:TAG;
            String header="bytes "+(test.equals("bad-range")?from+1:from)+"-"+to+"/"+SIZE;
            byte value=(byte)((test.equals("missing")||test.equals("weak"))&&from>0?'B':'A');
            return reply(206,to-from+1,value,tag,header);
        }
        @Override public InputStream getInputStream() throws IOException {
            getResponseCode();
            f.bodyReads.incrementAndGet();
            if(Set.of("pause-whole","unknown-space","publish-space").contains(f.scenario)){
                return new FilterInputStream(new ByteArrayInputStream(body)){
                    int readBytes;
                    @Override public int read(byte[] b,int off,int len)throws IOException{
                        if(f.scenario.equals("pause-whole")&&readBytes>0){
                            f.secondRange.countDown();
                            try{check(f.release.await(5,TimeUnit.SECONDS),"whole pause gate timed out");}
                            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                        }
                        // Reproduce writes consuming shared storage, or another job using space before publication.
                        if(f.scenario.equals("unknown-space"))Downloads.available=RESERVE+SIZE+SIZE/2-readBytes;
                        int n=super.read(b,off,len);
                        if(n>0)readBytes+=n;
                        if(n<0&&f.scenario.equals("publish-space"))Downloads.available=RESERVE+SIZE-1;
                        return n;
                    }
                };
            }
            if(!cut)return new ByteArrayInputStream(body);
            return new InputStream(){
                int left=SIZE/4;
                @Override public int read(){throw new UnsupportedOperationException();}
                @Override public int read(byte[] b,int off,int len)throws IOException{
                    if(left==0)throw new EOFException();int n=Math.min(left,len);Arrays.fill(b,off,off+n,(byte)'A');left-=n;return n;
                }
            };
        }
    }
    /** Run assertions even when JVM assertions are disabled. */
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    /** Start the unmodified public download entry point against the fixture. */
    private static String start(Path root,String url,String resume,int threads,int retries){
        return Engine.start(new Context(),root.toString(),url,"file.bin","direct","",threads,1,retries,0,resume);
    }
    /** A terminal status is recorded just before the worker releases its lock. */
    private static String resume(Path root,String url,String id)throws InterruptedException {
        String result;
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
        do{
            result=start(root,url,id,1,0);
            if(!"!BUSY".equals(result))return result;
            Thread.sleep(10);
        }while(System.nanoTime()<deadline);
        return result;
    }
    /** Read the public task status rather than inspecting internal worker fields. */
    private static String[] await(Path root,String id,String state)throws Exception {
        check(id.matches("[a-f0-9]{16}"),"start failed: "+id);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(System.nanoTime()<deadline){
            String[] row=Engine.status(root.toString(),id).trim().split("\t",-1);
            if(row.length>4&&!Set.of("queued","running").contains(row[2])){
                check(state.equals(row[2]),"expected "+state+", got "+row[2]);return row;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("unfinished job: "+state);
    }
    /** Verify every byte, not just the completed length. */
    private static void body(Path root,String id,int length,byte expected)throws IOException {
        byte[] bytes=Files.readAllBytes(root.resolve("downloads").resolve(id).resolve("published.bin"));
        check(bytes.length==length,"wrong result size");
        for(byte b:bytes)check(b==expected,"mixed file was published");
    }
    /** Check that a failed response never became a published file. */
    private static void absent(Path root,String id){
        check(!Files.exists(root.resolve("downloads").resolve(id).resolve("published.bin")),"failed file was published");
    }
    /** Build a real v1.3.4 checkpoint by pausing after one range has completed. */
    private static String pause(Path root)throws Exception {
        Fixture f=current=new Fixture("pause");String id=start(root,URL,"",1,0);
        try{
            check(f.secondRange.await(6,TimeUnit.SECONDS),"no second range");
            check("requested".equals(Engine.pause(root.toString(),id)),"pause not accepted");
        }finally{f.release.countDown();}
        String[] row=await(root,id,"paused");
        check(row[12].equals("1")&&Long.parseLong(row[5])>0,"no reusable range");
        return id;
    }
    /** A task's own temporary file is different from its published result. */
    private static Path part(Path root,String id){return root.resolve("downloads").resolve(id).resolve(".part");}
    /** Verify the preflight, streaming and final publication checks without allocating large files. */
    private static void spaceChecks(Path all)throws Exception {
        try{
            for(String scenario:new String[]{"stable","not-range","missing","huge"}){
                Fixture f=current=new Fixture(scenario);Path root=Files.createDirectory(all.resolve("space-"+scenario));
                Downloads.available=scenario.equals("huge")?Long.MAX_VALUE:RESERVE+2L*SIZE-1;
                String id=start(root,URL,"",1,0);
                String[] row=await(root,id,"failed");absent(root,id);
                check("SPACE".equals(row[13])&&f.bodyReads.get()==0&&!Files.exists(part(root,id)),"preflight did not reject before reading: "+scenario);
            }
            Path root=Files.createDirectory(all.resolve("space-resume"));
            Downloads.available=Long.MAX_VALUE;
            String id=pause(root);
            long retained=Long.parseLong(await(root,id,"paused")[5]);
            check(retained<SIZE&&Files.size(part(root,id))==SIZE,"fixture did not create a sparse checkpoint");
            Downloads.available=RESERVE+2L*SIZE-retained-1;
            Fixture insufficient=current=new Fixture("stable");
            check(id.equals(resume(root,URL,id)),"resume did not start");
            String[] failed=await(root,id,"failed");absent(root,id);
            check("SPACE".equals(failed[13])&&"1".equals(failed[12])&&insufficient.ranges.get()==0&&Files.exists(part(root,id)),"preallocated size counted as saved data, or valid checkpoint lost");
            Downloads.available++;
            current=new Fixture("stable");
            check(id.equals(resume(root,URL,id)),"resume at exact budget did not start");
            await(root,id,"done");body(root,id,SIZE,(byte)'A');
            for(String scenario:new String[]{"unknown-space","publish-space"}){
                current=new Fixture(scenario);Path target=Files.createDirectory(all.resolve(scenario));
                Downloads.available=RESERVE+2L*SIZE;
                String bad=start(target,URL,"",1,0);
                String[] row=await(target,bad,"failed");absent(target,bad);
                check("SPACE".equals(row[13])&&!Files.exists(part(target,bad)),"late shortage not handled: "+scenario);
                long received=Long.parseLong(row[5]);
                // A streaming SPACE error resets the failed attempt's progress; publication sees all bytes.
                check(received==(scenario.equals("publish-space")?SIZE:0),"shortage occurred in the wrong phase: "+scenario);
            }
        }finally{Downloads.available=Long.MAX_VALUE;}
    }
    /** Verify cleanup only for non-resumable jobs and only after the active writer has returned. */
    private static void cleanupChecks(Path all)throws Exception {
        Path root=Files.createDirectory(all.resolve("pause-whole"));
        Fixture pause=current=new Fixture("pause-whole");String id=start(root,URL,"",1,0);
        try{
            check(pause.secondRange.await(6,TimeUnit.SECONDS)&&Files.size(part(root,id))>0,"no partial whole-file bytes");
            check("requested".equals(Engine.pause(root.toString(),id)),"whole-file pause not accepted");
        }finally{pause.release.countDown();}
        check("0".equals(await(root,id,"paused")[12])&&!Files.exists(part(root,id)),"whole-file pause left temp data");
        absent(root,id);
        current=new Fixture("retry");
        String failed=start(root,URL,"",1,0);
        check("IO".equals(await(root,failed,"failed")[13])&&!Files.exists(part(root,failed)),"failed whole-file task left temp data");
        absent(root,failed);
        String interrupted="0123456789abcdef";
        Path orphan=part(root,interrupted);
        Files.createDirectory(orphan.getParent());
        Files.write(orphan,new byte[]{1,2,3});
        Files.writeString(orphan.resolveSibling("state"),"state=running\ntime=1\nresume=0\n");
        await(root,interrupted,"interrupted");
        check(!Files.exists(orphan),"interrupted whole-file task left temp data");
    }
    public static void main(String[] args)throws Exception {
        Path all=Files.createTempDirectory("yunx-engine-regression-");
        try{
            Path hosts=all.resolve("hosts");
            Files.write(hosts,Collections.singletonList("192.0.2.1 fixture.yunx.test"));
            System.setProperty("jdk.net.hosts.file",hosts.toString());
            java.net.URL.setURLStreamHandlerFactory(s->"https".equals(s)?new URLStreamHandler(){
                @Override protected URLConnection openConnection(URL u){return new Reply(u,current);}
            }:null);

            spaceChecks(all);
            cleanupChecks(all);
            for(String name:new String[]{"missing","weak","not-range","refuse-probe","list-tag","duplicate","retry","unknown-ok"}){
                Fixture f=current=new Fixture(name);Path root=Files.createDirectory(all.resolve(name));
                String id=start(root,URL,"",4,name.equals("retry")?1:0);
                String[] row=await(root,id,"done");
                body(root,id,name.equals("retry")?SIZE+113:SIZE,(byte)'B');
                check(f.ranges.get()==0&&f.full.get()==(name.equals("retry")?2:1)&&row[9].equals("1"),"improper full GET: "+name);
            }
            String initial="https://fixture.yunx.test/start.bin";
            Fixture f=current=new Fixture("stable");Path good=Files.createDirectory(all.resolve("stable"));
            String id=start(good,initial,"",4,0);await(good,id,"done");body(good,id,SIZE,(byte)'A');
            check(f.firstRequests.get()==1&&f.ranges.get()>1&&f.conditional.get()==f.ranges.get()&&f.full.get()==0,"unpinned range requests");
            for(String name:new String[]{"changed","untagged-part","precondition","bad-range","ignore-range","redirect","bad-full"}){
                Fixture bad=current=new Fixture(name);Path root=Files.createDirectory(all.resolve(name));
                String uid=start(root,URL,"",4,0);
                String[] row=await(root,uid,"failed");absent(root,uid);
                check(!row[12].equals("1")&&!Files.exists(part(root,uid)),"invalid checkpoint was kept: "+name);
                check(bad.redirected.get()==0,"range redirect was followed: "+name);
            }
            Path late=Files.createDirectory(all.resolve("late-change"));
            current=new Fixture("late-change");
            String switched=start(late,URL,"",1,0);
            String[] aborted=await(late,switched,"failed");absent(late,switched);
            check(Long.parseLong(aborted[5])>0&&"CHANGED".equals(aborted[13])&&"0".equals(aborted[12]),"file changed only after at least one valid range");
            Path resume=Files.createDirectory(all.resolve("resume"));String uid=pause(resume);
            current=new Fixture("stable");check(uid.equals(resume(resume,URL,uid)),"same target did not resume");
            String[] done=await(resume,uid,"done");body(resume,uid,SIZE,(byte)'A');
            check(Long.parseLong(done[14])>0,"no bytes reused");
            Path changed=Files.createDirectory(all.resolve("resume-target"));String old=pause(changed);
            Fixture other=current=new Fixture("stable");check(old.equals(resume(changed,URL+"?other=1",old)),"old task was not evaluated");
            String[] failed=await(changed,old,"failed");absent(changed,old);
            check("CHANGED".equals(failed[13])&&other.ranges.get()==0&&!Files.exists(part(changed,old)),"unsafe checkpoint was reused or kept for a different URI");
            // Simulate the missing fields of a v1.3.3 checkpoint, which must not be reused.
            Path legacy=Files.createDirectory(all.resolve("legacy-checkpoint"));String stale=pause(legacy);
            Path state=legacy.resolve("downloads").resolve(stale).resolve("state");
            Properties props=new Properties();
            try(InputStream in=Files.newInputStream(state)){props.load(in);}
            props.remove("checkpoint");props.remove("target");
            try(OutputStream out=Files.newOutputStream(state)){props.store(out,null);}
            check("0".equals(await(legacy,stale,"paused")[12])&&!Files.exists(part(legacy,stale)),"legacy checkpoint advertised or not reclaimed");
            Fixture unused=current=new Fixture("stable");
            check("!RESUME".equals(resume(legacy,URL,stale))&&unused.probes.get()==0,"unsafe legacy checkpoint read");
            absent(legacy,stale);
            System.out.println("PASS: space for temp + output (fresh/resumed/unknown/final); stopped and failed temp cleanup; whole fallback; pinned ranges and URI-scoped checkpoints");
        }finally{
            try(Stream<Path> paths=Files.walk(all)){
                for(Path p:(Iterable<Path>)paths.sorted(Comparator.reverseOrder())::iterator)Files.deleteIfExists(p);
            }
        }
    }
}
