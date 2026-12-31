// SPDX-License-Identifier: AGPL-3.0-only
// 2026-12-31: adapted first-party identity checks for the Operit WebView; see NOTICE.md.
// v1.3: first-party account verification, scoped to the current Android WebView profile.
package app.operit.yunx.login;
import android.webkit.CookieManager;
import org.json.JSONObject;
import java.io.*;
import java.net.URL;
import java.net.URI;
import java.util.regex.Pattern;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

final class Identity {
    // 1.3.2: keep the read-only identity request aligned with its provider's own web client.
    static final String DESKTOP="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) ";
    static String desktopUA(String version){return DESKTOP+"Chrome/"+version+" Safari/537.36";}
    static boolean verified(String s){return s.startsWith("name:");}
    static String verifyUA(String s){
        switch(s){
            case "quark":return DESKTOP+"quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.12-a038f7b798 Safari/537.36 Channel/pckk_other_ch";
            case "uc":return desktopUA("120.0.0.0");
            case "baidu":return desktopUA("124.0.0.0");
            default:return desktopUA("127.0.0.0");
        }
    }
    static final String[] SOURCES={"quark","uc","baidu","pan115","lanzou"};
    private static final String LANZOU_ORIGIN="https://pc.woozooo.com";
    private static final String LANZOU_DISK=LANZOU_ORIGIN+"/mydisk.php?item=files&action=index";
    private static final Set<String> LANZOU=new HashSet<>(Arrays.asList("ylogin","phpdisk_info","PHPSESSID"));
    private static final Pattern LANZOU_UID=Pattern.compile("\\buid['\"]?\\s*[=:]\\s*['\"]?[1-9][0-9]{0,19}(?![0-9])");
    private static final Pattern LANZOU_VEI=Pattern.compile("\\bvei['\"]?\\s*[=:]\\s*['\"][A-Za-z0-9_+/=\\-]{1,256}['\"]");
    static final ExecutorService WORK=Executors.newFixedThreadPool(4,r->{Thread t=new Thread(r,"yunx-identity");t.setDaemon(true);return t;});
    private static final Set<String> PAN115=new HashSet<>(Arrays.asList("UID","CID","SEID","KID","PHPSESSID","GST","USERSESSIONID"));
    // Explicit origins, independent of the URL a remote page may navigate to.
    static String origin(String s){
        switch(s){case "quark":return "https://pan.quark.cn";case "uc":return "https://drive.uc.cn";case "baidu":return "https://pan.baidu.com";case "pan115":return "https://115.com";case "lanzou":return LANZOU_ORIGIN;default:return "";}
    }
    // Parse capped Cookie values; reject characters that could add HTTP headers or cookie attributes.
    static Map<String,String> parse(String raw){
        Map<String,String> p=new LinkedHashMap<>();
        if(raw==null||raw.length()>49152||raw.indexOf(13)>=0||raw.indexOf(10)>=0)return p;
        if(raw.regionMatches(true,0,"Cookie:",0,7))raw=raw.substring(7);
        for(String entry:raw.split(";")){
            int eq=entry.indexOf('=');if(eq<1)continue;
            String k=entry.substring(0,eq).trim(),v=entry.substring(eq+1).trim();
            if(!k.matches("[a-zA-Z0-9!#$%&'*+.^_`|~\\-]{1,128}")||v.isEmpty()||v.length()>16384)continue;
            boolean valid=true;
            for(int i=0;i<v.length();i++){char c=v.charAt(i);if(c<=32||c>=127||c==34||c==44||c==59||c==92){valid=false;break;}}
            if(valid)p.putIfAbsent(k,v);
        }
        return p;
    }
    // Provider-specific gating from YunX. Seeing a plausible session is not proof of login.
    static boolean plausible(String s,Map<String,String> p){
        switch(s){case "quark":case "uc":return p.containsKey("__pus")&&p.containsKey("__puus");case "baidu":return p.containsKey("BDUSS")&&p.containsKey("STOKEN");case "pan115":return p.containsKey("UID")&&p.containsKey("SEID");case "lanzou":return p.containsKey("ylogin")&&p.containsKey("phpdisk_info");default:return false;}
    }
    // Baidu STOKEN is accepted only from the personal-drive domain; 115 may use two origins.
    static Map<String,String> sample(CookieManager cm,String s){
        Map<String,String> p=parse(cm.getCookie(origin(s)));
        if(s.equals("baidu")&&p.containsKey("STOKEN")){
            parse(cm.getCookie("https://baidu.com/")).forEach((k,v)->p.putIfAbsent(k,v));
        } else if(s.equals("pan115")){
            parse(cm.getCookie("https://webapi.115.com/")).forEach((k,v)->p.putIfAbsent(k,v)); restrict(s,p);
        }
        restrict(s,p);
        return p;
    }
    static void restrict(String s,Map<String,String> p){
        if(s.equals("pan115"))p.keySet().retainAll(PAN115);
        if(s.equals("lanzou"))p.keySet().retainAll(LANZOU);
    }
    // Serialize solely for native backup and first-party request code.
    static String header(Map<String,String> p){StringJoiner j=new StringJoiner("; ");p.forEach((k,v)->j.add(k+"="+v));return j.toString();}
    // Send cookies only to fixed HTTPS endpoints, with normal TLS verification and redirects disabled.
    static String verify(String s,Map<String,String> p){
        if(!plausible(s,p))return "out";
        if(s.equals("lanzou"))return verifyLanzou(p);
        String u=s.equals("baidu")?origin(s)+"/api/gettemplatevariable?clienttype=0&app_id=250528&web=1&fields=%5B%22username%22%2C%22uk%22%5D"
            :s.equals("pan115")?"https://webapi.115.com/user/info?ct=json":origin(s)+"/account/info";
        HttpsURLConnection conn=null;
        try{
            conn=(HttpsURLConnection)new URL(u).openConnection();conn.setInstanceFollowRedirects(false);conn.setUseCaches(false);
            conn.setConnectTimeout(4500);conn.setReadTimeout(5000);
            conn.setRequestProperty("Accept",s.equals("pan115")?"application/json, text/plain, */*":"application/json");
            conn.setRequestProperty("User-Agent",verifyUA(s));
            if(s.equals("pan115")){
                conn.setRequestProperty("X-Requested-With","XMLHttpRequest");
                conn.setRequestProperty("Referer",origin(s)+"/");
            }
            conn.setRequestProperty("Cookie",header(p));
            int code=conn.getResponseCode();if(code==401)return "out";if(code!=200)return "";
            try(InputStream in=conn.getInputStream()){return response(s,new JSONObject(new String(Portable.read(in,65536),StandardCharsets.UTF_8)));}
        }catch(Exception ignored){return "";}finally{if(conn!=null)conn.disconnect();}
    }
    // Read the provider's own personal-drive page; don't follow login redirects with supplied cookies.
    private static String verifyLanzou(Map<String,String> p){
        HttpsURLConnection conn=null;
        try{
            conn=(HttpsURLConnection)new URL(LANZOU_DISK).openConnection();
            conn.setInstanceFollowRedirects(false);conn.setUseCaches(false);
            conn.setConnectTimeout(4500);conn.setReadTimeout(5000);
            conn.setRequestProperty("User-Agent",desktopUA("131.0.0.0"));
            conn.setRequestProperty("Accept","text/html");
            conn.setRequestProperty("Referer",LANZOU_ORIGIN+"/mydisk.php");
            conn.setRequestProperty("Cookie",header(p));
            int code=conn.getResponseCode();
            if(code!=200)return lanzouResult(code,conn.getHeaderField("Location"),"");
            try(InputStream in=conn.getInputStream()){
                return lanzouResult(code,null,new String(Portable.read(in,524288),StandardCharsets.UTF_8));
            }
        }catch(Exception ignored){return "";}finally{if(conn!=null)conn.disconnect();}
    }
    static String lanzouResult(int code,String location,String page){
        if(code==401)return "out";
        if(code>=300&&code<400&&location!=null)try{
            URI target=URI.create(LANZOU_DISK).resolve(location);
            String host=target.getHost(), path=target.getPath();
            if("https".equalsIgnoreCase(target.getScheme())&&target.getUserInfo()==null&&
                (("pc.woozooo.com".equalsIgnoreCase(host)&&("/acc.php".equals(path)||"/account.php".equals(path)))||
                 ("accounts.woozooo.com".equalsIgnoreCase(host)&&"/accounts.php".equals(path))))return "out";
        }catch(IllegalArgumentException ignored){}
        if(code!=200)return "";
        // Require the file-management route and both server-rendered personal-drive parameters.
        return page.contains("/doupload.php?uid=")&&LANZOU_UID.matcher(page).find()&&LANZOU_VEI.matcher(page).find()?"name:":"";
    }
    // Authentication and display name are separate. Require actual account evidence, not a bare success flag.
    static String response(String s,JSONObject j){
        if(s.equals("baidu")){
            int e=j.optInt("errno",-999);if(e==-6)return "out";
            JSONObject obj=j.optJSONObject("result");if(e!=0||obj==null)return "";
            return named(obj.optString("username",""),hasId(obj,"uk"));
        }
        if(s.equals("pan115")){
            if(!j.optBoolean("state"))return j.optInt("errno",j.optInt("errNo",-1))==990001?"out":"";
            JSONObject obj=j.optJSONObject("data");
            if(obj==null)return j.opt("data") instanceof String?named(j.optString("data"),false):"";
            return named(obj.optString("user_name",obj.optString("nickname","")),hasId(obj,"user_id"));
        }
        if((s.equals("quark")||s.equals("uc"))&&j.optBoolean("success")){
            JSONObject obj=j.optJSONObject("data");if(obj!=null){
                if(obj.length()==0)return "out";
                return named(obj.optString("nickname",""),hasId(obj,"uid")||hasId(obj,"user_id"));
            }
        }
        return "";
    }
    // Stable numeric account IDs prove an account without exposing its identifier as a display label.
    private static boolean hasId(JSONObject obj,String k){return obj.optString(k,"").matches("[1-9][0-9]{0,31}");}
    // A verified account may have no safe display name; never fall back to a backup-supplied nickname.
    private static String named(String raw,boolean hasId){
        String n=Account.clean(raw);return !n.isEmpty()||hasId?"name:"+n:"";
    }
}