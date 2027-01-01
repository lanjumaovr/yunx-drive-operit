// SPDX-License-Identifier: AGPL-3.0-only
// 2026-12-31: independent Android window; the dashboard is never replaced by a web node.
package app.operit.yunx.login;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Handler;
import android.os.Looper;
import java.util.Map;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.UserAgentMetadata;
import java.util.Collections;
import app.operit.yunx.v1.Engine;
import java.net.URI;
import java.util.Locale;
import static android.view.ViewGroup.LayoutParams.*;

public final class Login {
    // A process-wide lease shared by API and dashboard DEX instances, with no Activity stored in it.
    private static final String WINDOW_LOCK="app.operit.yunx.account_window";
    static final String ROOT="/sdcard/Download/Operit/dev_package/yunx_drive";
    private final Activity a;
    private final String source, url, referer, resume;
    private final int threads, jobs, retry, limit;
    private Dialog dialog;
    private WebView web;
    private TextView status;
    private ProgressBar progress;
    private boolean failed, closed;
    private int sequence;
    private String profile, previous;
    private long generation;
    private Runnable done=()->{};
    private Spaces spaces;
    private boolean loginMode, autoLogin, pending;
    private int attempts;
    private long lastProbe;
    private Map<String,String> sample;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable watch=this::watchLogin;
    // Refresh from the registered profile without visiting a website in the foreground.
    public static boolean refresh(Activity a) {
        if(a==null||a.isDestroyed()||a.isFinishing()||!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))return false;
        return new Handler(Looper.getMainLooper()).post(()->{
            if(a.isDestroyed()||a.isFinishing())return;
            try{new Spaces(a).refresh();}
            catch(RuntimeException|LinkageError ignored){}
        });
    }
    // Only typed display metadata is visible to the login tab.
    public static String accounts(Context context) { return Spaces.summary(context); }


    // Host and port checks also apply to redirects; never forward a login redirect externally.
    static String host(String url) {
        if (url==null || url.length()>16384 || url.indexOf('\\')>=0) return "";
        try {
            URI u = URI.create(url);
            if (!"https".equalsIgnoreCase(u.getScheme()) || u.getRawUserInfo()!=null ||
                    (u.getPort()!=-1 && u.getPort()!=443) || u.getHost()==null) return "";
            return u.getHost().toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) { return ""; }
    }
    static boolean trusted(String source, String url) {
        String h=host(url), domains;
        switch(source) {
            case "quark": domains="quark.cn"; break;
            case "uc": domains="uc.cn"; break;
            case "xunlei": domains="xunlei.com"; break;
            case "baidu": domains="baidu.com"; break;
            case "mobile": domains="139.com 10086.cn"; break;
            case "pan123": domains="123pan.com 123pan.cn 123865.com 123684.com 123912.com"; break;
            case "pan115": domains="115.com 115cdn.com 115rc.com"; break;
            case "guangya": domains="guangyapan.com"; break;
            case "lanzou": domains="lanzou.com woozooo.com"; break;
            case "ilanzou": domains="ilanzou.com"; break;
            default: return false;
        }
        for (String suffix : domains.split(" ")) if (h.equals(suffix)||h.endsWith("."+suffix)) return true;
        return false;
    }
    private Login(Activity activity,String s,String page,String ref,int t,int j,int r,int k,String id) {
        a=activity; source=s; url=page; referer=ref; threads=t; jobs=j; retry=r; limit=k; resume=id;
    }
    // Serialize native flows across class loaders using the process-shared main queue and lock.
    private static String occupy(Activity a) {
        synchronized(WINDOW_LOCK.intern()){
            String current=System.getProperty(WINDOW_LOCK,"");
            String owner=Integer.toHexString(System.identityHashCode(a))+":";
            if(current.startsWith(owner))return "";
            String token=owner+java.util.UUID.randomUUID();
            System.setProperty(WINDOW_LOCK,token);
            return token;
        }
    }
    private static void release(String token) {
        synchronized(WINDOW_LOCK.intern()){
            if(token.equals(System.getProperty(WINDOW_LOCK)))System.clearProperty(WINDOW_LOCK);
        }
    }
    // Use a real foreground Activity and a truthful launch result, never claim the user finished the flow.
    public static String request(Activity a,String op,String s,String page,String ref,int t,int j,int r,int k,String id) {
        if(a==null||a.isFinishing()||a.isDestroyed())return "no_activity";
        boolean webOp="web".equals(op)||"login".equals(op);
        if(webOp&&(!trusted(s,page)||!trusted(s,ref)))return "bad_url";
        if(!webOp&&!"import_pick".equals(op)&&!"official_export".equals(op)&&!"clear_all".equals(op))return "bad_operation";
        java.util.concurrent.FutureTask<String> launch=new java.util.concurrent.FutureTask<>(()->{
            if(a.isFinishing()||a.isDestroyed())return "no_activity";
            if(!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))return "unsupported";
            String token=occupy(a);
            if(token.isEmpty())return "busy";
            Login w=new Login(a,s,page,ref,t,j,r,k,id);
            w.done=()->release(token);
            try{
                if("clear_all".equals(op)){
                    w.confirmClear();
                }else{
                    w.spaces=new Spaces(a);
                    w.spaces.retryRetired();
                    if(webOp){
                        w.loginMode="login".equals(op)&&Account.supported(s);
                        w.autoLogin=w.loginMode;
                        w.generation=w.spaces.generation();
                        w.previous=w.spaces.selected(s);
                        w.open(w.loginMode?w.spaces.stage():w.spaces.profile(s));
                    }else if("import_pick".equals(op))w.spaces.chooseDocument(w.done);
                    else w.spaces.password(null,w.done);
                }
                return "opened";
            }catch(RuntimeException|LinkageError ex){w.close();return "error";}
        });
        if(Looper.myLooper()==Looper.getMainLooper())launch.run();
        else if(!new Handler(Looper.getMainLooper()).post(launch))return "error";
        try{return launch.get(2500,java.util.concurrent.TimeUnit.MILLISECONDS);}
        catch(java.util.concurrent.TimeoutException e){return "pending";}
        catch(InterruptedException e){Thread.currentThread().interrupt();return "pending";}
        catch(java.util.concurrent.ExecutionException e){return "error";}
    }
    // Only this explicit local positive button can invoke full account reset.
    private void confirmClear(){
        AlertDialog confirm=new AlertDialog.Builder(a).setTitle("清理全部登录状态")
            .setMessage("将退出云析助手中所有网盘的登录，并清理本插件的独立网页会话。下次使用需重新登录。\n\n不会删除下载文件、任务、下载设置或 .yunx 备份；不影响浏览器及云析原版。")
            .setNegativeButton("取消",null).setPositiveButton("确认清理",null).create();
        dialog=confirm;
        confirm.setOnDismissListener(d->done.run());
        confirm.show();
        confirm.getButton(-1).setOnClickListener(v->{
            confirm.getButton(-1).setEnabled(false);
            confirm.getButton(-2).setEnabled(false);
            confirm.setCancelable(false);
            confirm.setMessage("正在清理本插件的登录状态…");
            try{
                new Spaces(a).reset(result->{
                    confirm.dismiss();
                    String summary=!result.detached?"未能写入清理状态，请重试。":result.unfinished>0
                        ?"登录状态已全部解除，部分旧网页数据待重启后清理。重启 Operit 并进入账号页可重试。"
                        :result.retired>0?"已清理全部登录状态。剩余的空闲网页档案将在重启 Operit 后尝试移除。"
                        :"已清理全部登录状态。";
                    if(!a.isFinishing()&&!a.isDestroyed())tell(summary);
                });
            }catch(RuntimeException|LinkageError e){confirm.dismiss();tell("无法完成清理，请检查系统 WebView 后重试。");}
        });
    }
    private void tell(String msg) { Toast.makeText(a,msg,Toast.LENGTH_SHORT).show(); }
    // Only the original user-selected public entry goes to the system handler.
    private void external() {
        try { a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)); }
        catch (RuntimeException e) { tell("请检查默认浏览器"); }
    }
    private void action(LinearLayout bar,String name,Runnable work) {
        Button b = new Button(dialog.getContext()); b.setText(name); b.setTextSize(13); b.setPadding(0,0,0,0);
        b.setOnClickListener(v -> { if (!closed) work.run(); });
        bar.addView(b,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
    }
    // Native layout with a bounded viewport, permanently reachable controls and a white surface.
    private void open(String slot) {
        profile=slot;
        dialog=new Dialog(a,android.R.style.Theme_Material_Light_NoActionBar);
        dialog.setOnDismissListener(d -> dispose());
        dialog.setOnKeyListener((d,key,e)->{
            if (key!=KeyEvent.KEYCODE_BACK) return false;
            if (e.getAction()==KeyEvent.ACTION_UP && !closed) back();
            return true;
        });
        LinearLayout root=new LinearLayout(dialog.getContext()); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        LinearLayout bar=new LinearLayout(a);
        action(bar,"关闭",this::close); action(bar,"后退",this::back);
        action(bar,"重试",()->web.loadUrl(url));
        if(!autoLogin)action(bar,"保存并关闭",this::saveLogin);
        else action(bar,"核验并保存",this::checkLogin);
        action(bar,"浏览器",this::external);
        root.addView(bar,MATCH_PARENT,WRAP_CONTENT);
        status=new TextView(a); status.setTextColor(Color.rgb(42,57,82)); status.setPadding(20,10,20,10);
        status.setText("打开中 · "+host(url)); root.addView(status,MATCH_PARENT,WRAP_CONTENT);
        progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
        root.addView(progress,MATCH_PARENT,WRAP_CONTENT);
        web=new WebView(a);
        configure(web,slot,source);
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onProgressChanged(WebView w,int value){ if (!closed) progress.setProgress(value); }
        });
        web.setDownloadListener((u,ua,disposition,mime,length)->download(u,disposition,mime));
        root.addView(web,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        dialog.setContentView(root); dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show(); dialog.getWindow().setLayout(MATCH_PARENT,MATCH_PARENT);
        web.loadUrl(url);
        if(autoLogin)main.postDelayed(watch,1200);
    }
    // Bind before navigating. Never use the shared default profile if isolation is unavailable.
    static void configure(WebView web, String slot, String source) {
        WebViewCompat.setProfile(web,slot);
        if (!slot.equals(WebViewCompat.getProfile(web).getName())) throw new IllegalStateException();
        WebViewCompat.getProfile(web).getCookieManager().setAcceptThirdPartyCookies(web,false);
        WebSettings s=web.getSettings();
        s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false); s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setSafeBrowsingEnabled(true); s.setDomStorageEnabled(true); s.setJavaScriptEnabled(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false); s.setSupportMultipleWindows(false);
        s.setUseWideViewPort(true); s.setLoadWithOverviewMode(true); s.setBuiltInZoomControls(true); s.setDisplayZoomControls(false);
        // Match upstream's Windows desktop login entries for 115/123 and 迅雷's desktop site.
        if(source.equals("pan115")||source.equals("pan123"))s.setUserAgentString(Identity.desktopUA("127.0.0.0"));
        else if(source.equals("xunlei")){
            s.setUserAgentString(Identity.desktopUA("131.0.0.0"));
            desktopHints(s);
        }else if (!source.equals("mobile")) {
            String ua=s.getUserAgentString();
            int i=ua.indexOf("Chrome/");
            if (i>=0) {
                String version=ua.substring(i).split(" ")[0];
                s.setUserAgentString("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "+version+" Safari/537.36");
            }
        }
        if(source.equals("pan115")||source.equals("pan123")||source.equals("xunlei")||source.equals("mobile"))try{
            if(WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s,Collections.emptySet());
        }catch(RuntimeException|LinkageError ignored){}
        web.setBackgroundColor(Color.WHITE);
    }
    // Consistent desktop hints keep the official desktop sign-in form from falling back to a mobile promo page.
    private static void desktopHints(WebSettings s){
        try{if(WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)){
            UserAgentMetadata.BrandVersion chrome=new UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium")
                .setMajorVersion("131").setFullVersion("131.0.0.0").build();
            WebSettingsCompat.setUserAgentMetadata(s,new UserAgentMetadata.Builder().setBrandVersionList(Collections.singletonList(chrome))
                .setFullVersion("131.0.0.0").setPlatform("Windows").setPlatformVersion("10.0.0").setArchitecture("x86")
                .setModel("").setBitness(64).setMobile(false).setWow64(false).build());
        }}catch(RuntimeException|LinkageError ignored){}
    }
    // Layout only: no access to credentials or origin storage.
    private void layoutLoginPage(WebView w){
        if(source.equals("xunlei")){
            w.evaluateJavascript("(function(){var h=document.head;if(!h)return;var m=h.querySelector('meta[name=viewport]');if(!m){m=document.createElement('meta');m.name='viewport';h.appendChild(m)}m.content='width=520';var s=document.getElementById('yx-login-layout');if(!s){s=document.createElement('style');s.id='yx-login-layout';h.appendChild(s)}s.textContent='html,body,#__nuxt,#__layout,.wrapper,.login-page{height:auto!important;overflow:visible!important}.pan-share-web-content .banner-wrap{display:none!important}.pan-share-web-content .login-web{width:100%!important}.login-web iframe{width:400px!important;max-width:100%!important}';window.dispatchEvent(new Event('resize'))})()",null);
        }else if(source.equals("pan115")||source.equals("pan123")){
            w.evaluateJavascript("(function(){var h=document.head;if(!h)return;var m=h.querySelector('meta[name=viewport]');if(!m){m=document.createElement('meta');m.name='viewport';h.appendChild(m)}m.content='width=device-width,initial-scale=1.0,maximum-scale=5.0,user-scalable=yes';window.dispatchEvent(new Event('resize'))})()",null);
        }
    }
    private void back() { if (web!=null && web.canGoBack()) web.goBack(); else close(); }
    // For unsupported providers, keep native WebView persistence without making a login claim.
    private void saveLogin() {
        if(generation!=spaces.generation()){tell("登录状态已被清理，请重新打开。");close();return;}
        if(!flush()){tell("未能保存网页会话");return;}
        if(!Account.supported(source)&&!spaces.markWebSaved(source,profile)){
            tell("未能保存当前网页档案，请重新打开。");return;
        }
        tell("已保存网页会话");close();
    }
    // Automatic detection and the manual fallback share the same first-party verifier.
    private void watchLogin() {
        if(closed||!autoLogin||web==null)return;
        if(++attempts<=600)main.postDelayed(watch,1200);
        probeLogin(false);
    }
    private void checkLogin(){probeLogin(true);}
    private void probeLogin(boolean manual) {
        if(closed||web==null||!trusted(source,web.getUrl())){if(manual)tell("请先打开官网并完成登录");return;}
        if(pending){if(manual)tell("正在向官网核验，请稍候");return;}
        if(failed&&!manual)return;
        try {
            CookieManager manager=WebViewCompat.getProfile(web).getCookieManager();
            Map<String,String> now=Identity.sample(manager,source), before=sample;
            sample=now;
            if(!Identity.plausible(source,now)){
                if(manual)status.setText("官网尚未写入完整登录信息，请先完成登录");return;
            }
            if(!manual&&(!now.equals(before)||android.os.SystemClock.elapsedRealtime()-lastProbe<7500))return;
            status.setText("已检测到登录信息 · 正在向官网核验…");
            lastProbe=android.os.SystemClock.elapsedRealtime();pending=true;int stamp=sequence;
            Identity.WORK.execute(()->{
                String result=Identity.verify(source,now);
                main.post(()->{
                    pending=false;
                    if(closed||stamp!=sequence||generation!=spaces.generation()||!trusted(source,web.getUrl()))return;
                    try {
                        if(!now.equals(Identity.sample(manager,source))){
                            if(manual)status.setText("官网仍在更新会话，请稍后再试");return;
                        }
                        if(Identity.verified(result)){
                            if(!flush()){status.setText("已通过核验，但无法保存；将自动重试");return;}
                            if(!spaces.promote(source,previous,profile,result,generation)){
                                tell("登录状态已被其他操作更新，请重新打开登录页。");close();return;
                            }
                            tell(result.length()==5?"已登录":"已登录 · "+result.substring(5));close();
                        }else status.setText(result.equals("out")?"官网尚未确认登录 · 请完成登录后再试":"官网暂无法核验 · 原登录未覆盖");
                    }catch(RuntimeException|LinkageError ignored){}
                });
            });
        }catch(RuntimeException|LinkageError ignored){pending=false;}
    }
    private boolean flush() {
        if (web==null) return false;
        try { WebViewCompat.getProfile(web).getCookieManager().flush(); return true; }
        catch (RuntimeException|LinkageError ignored) { return false; }
    }
    private void close() {
        if (dialog!=null && dialog.isShowing()) dialog.dismiss();
        dispose();
    }
    private void dispose() {
        if (closed) return;
        closed=true; sequence++; main.removeCallbacks(watch); sample=null;
        if (web!=null) {
            flush();
            try {
                if (web.getParent() instanceof ViewGroup) ((ViewGroup)web.getParent()).removeView(web);
                web.stopLoading(); web.destroy();
            } catch (RuntimeException ignored) { }
            web=null;
        }
        try{if(loginMode&&spaces!=null)spaces.discard(profile);}
        finally{done.run();}
    }
    private void error(String msg) {
        if (closed) return;
        failed=true; sample=null; progress.setVisibility(View.INVISIBLE); status.setText(msg+" · 可重试或用浏览器打开");
    }
    // Correctly distinguish failed main documents from individual failed page resources.
    private final class Client extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) {
            if (trusted(source,r.getUrl().toString())) return false;
            // App intents and off-site windows stay blocked, but don't invalidate the last trusted page.
            if(r.isForMainFrame()&&!closed)status.setText("已拦截非本站跳转 · 如需可用浏览器打开");
            return true;
        }
        @Override public void onPageStarted(WebView w,String u,Bitmap icon) {
            if (closed) return;
            if (!trusted(source,u)) { w.stopLoading(); error("已拦截非本站地址"); return; }
            sample=null; failed=false;
            status.setText("加载中 · "+host(u)); progress.setVisibility(View.VISIBLE);
            int seq=++sequence;
            w.postDelayed(()->{ if (!closed && seq==sequence && !failed) error("加载超过 15 秒"); },15000);
        }
        @Override public void onPageFinished(WebView w,String u) {
            if (closed || !trusted(source,u) || !u.equals(w.getUrl())) return;
            sequence++; progress.setVisibility(View.INVISIBLE);
            if(w.getContentHeight()>0)failed=false;
            layoutLoginPage(w);
            if (!failed) status.setText(host(u)+" · 请在官网确认登录");
            int stamp=sequence;
            w.postDelayed(()->{ if (!closed && stamp==sequence && !failed && w.getContentHeight()==0) error("网页没有显示内容"); },3000);
        }
        @Override public void onReceivedError(WebView w,WebResourceRequest r,WebResourceError e) {
            if (r.isForMainFrame()) error("网页加载失败 ("+e.getErrorCode()+")");
        }
        @Override public void onReceivedHttpError(WebView w,WebResourceRequest r,WebResourceResponse e) {
            if (r.isForMainFrame()) error("网站返回 HTTP "+e.getStatusCode());
        }
        @Override public void onReceivedSslError(WebView w,SslErrorHandler h,SslError e) { h.cancel(); error("证书校验失败"); }
        @Override public boolean onRenderProcessGone(WebView w,RenderProcessGoneDetail detail) {
            if (closed) return true;
            if (w.getParent() instanceof ViewGroup) ((ViewGroup)w.getParent()).removeView(w);
            web=null; w.destroy(); close(); tell("网页进程退出，已返回。可改用浏览器。"); return true;
        }
    }
    // Preserve explicit public HTTPS download handoff; no browser request headers are transferred.
    private void download(String u,String disposition,String mime) {
        if (closed) return;
        String h=host(u);
        if (!h.matches("[a-z0-9.-]+[.][a-z]{2,63}") || !trusted(source,web.getUrl())) {
            tell("网页未提供独立 HTTPS 地址"); return;
        }
        String filename=URLUtil.guessFileName(u,disposition,mime).replaceAll("[\\p{Cntrl}\\p{Cf}]","_");
        String safe=filename.substring(0,Math.min(150,filename.length()));
        new AlertDialog.Builder(a).setTitle("网页请求下载").setMessage(h+"\n"+safe+"\n不带网页登录凭据，进度见任务页。")
            .setNegativeButton("取消",null).setPositiveButton("确认下载",(d,i)->{
                new Thread(()->{
                    String task=Engine.start(a.getApplicationContext(),ROOT,u,safe,source,referer,threads,jobs,retry,limit,resume);
                    a.runOnUiThread(()->{ if (!a.isDestroyed()) tell(task.startsWith("!")?"未能提交任务":"已提交，请在任务页刷新"); });
                },"yunx-download").start();
            }).show();
    }
}