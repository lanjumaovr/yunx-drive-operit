// SPDX-License-Identifier: AGPL-3.0-only
// v1.3.1: verify new sessions in isolated profiles, then replace only the relevant provider.
package app.operit.yunx.login;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.Context;
import android.net.Uri;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.ActivityResultRegistryOwner;
import androidx.activity.result.contract.ActivityResultContracts;
import java.util.function.Consumer;
import org.json.JSONObject;
import org.json.JSONArray;
import android.webkit.CookieManager;
import app.operit.yunx.v1.Downloads;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

final class Spaces {
    private final Activity a;
    private final SharedPreferences prefs;
    private final ProfileStore store;

    // Private registry prevents selection of host or other plugins' browser profiles.
    Spaces(Activity activity) {
        a = activity;
        store = ProfileStore.getInstance();
        prefs = a.getSharedPreferences(PREF, 0);
    }

    // Reuse the existing profile for accounts not yet replaced; the old registry is migration-only.
    private static String slotKey(String source){return "provider_slot_"+source;}
    private static String selected(SharedPreferences prefs,String source){
        String local=prefs.getString(slotKey(source),null);
        if(local!=null)return local;
        String active=prefs.getString("active",null);
        return active==null?null:"yunx_drive_"+active;
    }
    String selected(String source){return selected(prefs,source);}
    private boolean exists(String slot){return SessionReset.owns(slot)&&prefs.getBoolean(slot,false)&&store.getProfile(slot)!=null;}
    String profile(String source){
        String slot=selected(source);
        if(exists(slot))return slot;
        slot=stage();
        if(!prefs.edit().putBoolean(slot,true).putString(slotKey(source),slot).commit())throw new IllegalStateException();
        return slot;
    }
    // Stage a new profile without affecting any active provider.
    String stage(){
        String slot="yunx_drive_"+UUID.randomUUID();store.getOrCreateProfile(slot);return slot;
    }
    // Failed/cancelled preparations must not alter the selected provider or its old WebView.
    void discard(String slot){
        if(!SessionReset.owns(slot)||prefs.getBoolean(slot,false)||prefs.getStringSet(RETIRED,Collections.emptySet()).contains(slot))return;
        try{if(store.deleteProfile(slot))return;}catch(RuntimeException ignored){}
        try{if(store.getProfile(slot)!=null)store.getProfile(slot).getCookieManager().removeAllCookies(null);}catch(RuntimeException ignored){}
    }
    // Mark a persistent web profile as saved, without claiming its website authenticated.
    boolean markWebSaved(String source,String slot){
        return !Account.supported(source)&&slot!=null&&Objects.equals(slot,selected(source))&&exists(slot)
            && prefs.edit().putBoolean("web_saved_"+slot+"_"+source,true).commit();
    }
    // Atomically select a first-party-verified profile, even if the server omitted an optional nickname.
    boolean promote(String source,String from,String slot,String result,long generation){
        if(generation!=generation()||!Account.supported(source)||!Identity.verified(result)||!Objects.equals(from,selected(source)))return false;
        String k=prefix(slot,source);
        return prefs.edit().putBoolean(slot,true).putString(slotKey(source),slot)
            .putString(k,"verified").putString(k+"_name",result.substring(5)).putLong(k+"_at",System.currentTimeMillis()).commit();
    }
    private static final String PREF="yunx_drive_local_v1";
    private static final String RETIRED="retired_profiles", GENERATION="account_generation";
    private static final String PROCESS_ID=Process.myPid()+":"+Process.getStartElapsedRealtime();
    private static final String[] PROVIDERS=Identity.SOURCES;

    // Compare a persistent generation across JS runtimes, including imports started before a reset.
    long generation(){return prefs.getLong(GENERATION,0L);}

    // Retry only already detached profiles after a process change; do not load them before deleting.
    void retryRetired(){
        for(String name:new LinkedHashSet<>(prefs.getStringSet(RETIRED,Collections.emptySet()))) {
            if(SessionReset.owns(name)&&!PROCESS_ID.equals(prefs.getString("retired_process_"+name,""))&&deleteProfile(name))forgetRetired(name);
        }
    }
    private boolean deleteProfile(String name){
        try{store.deleteProfile(name);return !store.getAllProfileNames().contains(name);}
        catch(RuntimeException|LinkageError refused){return false;}
    }
    private void forgetRetired(String name){
        Set<String> remaining=new LinkedHashSet<>(prefs.getStringSet(RETIRED,Collections.emptySet()));
        if(remaining.remove(name))prefs.edit().putStringSet(RETIRED,remaining).remove("retired_process_"+name).apply();
    }
    // WebKit can refuse to remove loaded profiles; erase only the isolated profile's session stores.
    private void eraseLoaded(String name,Consumer<Boolean> done){
        Handler main=new Handler(Looper.getMainLooper());
        boolean[] ended={false};
        Consumer<Boolean> finish=ok->{if(!ended[0]){ended[0]=true;done.accept(ok);}};
        main.postDelayed(()->finish.accept(false),8000);
        try{
            Profile profile=store.getProfile(name);
            if(profile==null){finish.accept(true);return;}
            profile.getWebStorage().deleteAllData();
            profile.getGeolocationPermissions().clearAll();
            CookieManager cookies=profile.getCookieManager();
            cookies.removeAllCookies(removed->{
                try{cookies.flush();finish.accept(!cookies.hasCookies());}
                catch(RuntimeException|LinkageError e){finish.accept(false);}
            });
        }catch(RuntimeException|LinkageError refused){finish.accept(false);}
    }
    // Clear only this package's account registry and invalidate any in-flight login/import writes.
    private boolean detach(Set<String> retired){
        Map<String,?> before=prefs.getAll();
        SharedPreferences.Editor edit=prefs.edit().clear().putLong(GENERATION,generation()+1).putStringSet(RETIRED,retired);
        for(String name:retired)edit.putString("retired_process_"+name,PROCESS_ID);
        if(edit.commit())return true;
        // Android updates the in-memory preferences before reporting a disk failure.
        SharedPreferences.Editor undo=prefs.edit().clear();
        for(Map.Entry<String,?> entry:before.entrySet()){
            String key=entry.getKey();Object value=entry.getValue();
            if(value instanceof String)undo.putString(key,(String)value);
            else if(value instanceof Boolean)undo.putBoolean(key,(Boolean)value);
            else if(value instanceof Long)undo.putLong(key,(Long)value);
            else if(value instanceof Integer)undo.putInt(key,(Integer)value);
            else if(value instanceof Float)undo.putFloat(key,(Float)value);
            else if(value instanceof Set){
                Set<String> copy=new LinkedHashSet<>();
                for(Object item:(Set<?>)value)if(item instanceof String)copy.add((String)item);
                undo.putStringSet(key,copy);
            }
        }
        undo.apply();
        return false;
    }
    // The confirmed native window is the only caller of full account reset.
    void reset(Consumer<SessionReset.Report> done){
        SessionReset.run(new SessionReset.Backend(){
            public Iterable<String> profiles(){return store.getAllProfileNames();}
            public boolean detach(Set<String> retired){return Spaces.this.detach(retired);}
            public boolean delete(String name){return deleteProfile(name);}
            public void eraseLoaded(String name,Consumer<Boolean> next){Spaces.this.eraseLoaded(name,next);}
            public void forget(String name){forgetRetired(name);}
        },done);
    }
    private static final long MAX_AGE=10*60*1000L;
    private static String prefix(String slot,String source) { return "account_"+slot+"_"+source; }
    // Metadata stays app-private and scoped to the exact profile used by the web window.
    static void record(Context c,String slot,String source,String result) {
        if (slot==null || !Account.supported(source)) return;
        SharedPreferences prefs=c.getSharedPreferences(PREF,0);
        String k=prefix(slot,source);
        String state=Identity.verified(result) ? "verified" : result.equals("out") ? "signed_out" : "unknown";
        SharedPreferences.Editor change=prefs.edit().putString(k,state).putLong(k+"_at",System.currentTimeMillis());
        if (state.equals("verified")) change.putString(k+"_name",result.substring(5));
        else if (state.equals("signed_out")) change.remove(k+"_name");
        change.apply();
    }
    // Snapshot is metadata only; never touches Cookies, localStorage or other providers' state.
    static String summary(Context c) {
        SharedPreferences prefs=c.getSharedPreferences(PREF,0);
        long now=System.currentTimeMillis();
        JSONObject result=new JSONObject();
        for(String s:PROVIDERS) try {
            String slot=selected(prefs,s);if(slot==null)continue;
            String k=prefix(slot,s), state=prefs.getString(k,"unknown"), label=Account.clean(prefs.getString(k+"_name",""));
            long age=now-prefs.getLong(k+"_at",0L);
            boolean fresh=age>=0 && age<=MAX_AGE;
            JSONObject item=new JSONObject();
            boolean oldWeb=s.equals("lanzou")&&!fresh&&prefs.getBoolean("web_saved_"+slot+"_"+s,false);
            item.put("state", fresh && (state.equals("signed_out")||state.equals("verified")) ? state : oldWeb?"saved_web":"unknown");
            if(!label.isEmpty())item.put("name",label);
            result.put(s,item);
        } catch (Exception ignored) { }
        for(String s:new String[]{"xunlei","mobile","pan123","guangya","ilanzou"})try{
            String slot=selected(prefs,s);
            if(slot!=null && prefs.getBoolean("web_saved_"+slot+"_"+s,false))result.put(s,new JSONObject().put("state","saved_web"));
        }catch(Exception ignored){}
        return result.toString();
    }
    // One live check per provider on entry. Ignore stale results after an account is replaced.
    void refresh(){
        retryRetired();
        long generation=generation();
        for(String source:PROVIDERS){
            String slot=selected(source);if(!exists(slot))continue;
            CookieManager cm=store.getProfile(slot).getCookieManager();Map<String,String> pairs=Identity.sample(cm,source);
            if(!Identity.plausible(source,pairs)){
                if(source.equals("lanzou")&&prefs.getBoolean("web_saved_"+slot+"_"+source,false))continue;
                record(a,slot,source,"out");continue;
            }
            Identity.WORK.execute(()->{
                String result=Identity.verify(source,pairs);
                a.runOnUiThread(()->{
                    if(a.isDestroyed()||a.isFinishing()||generation!=generation()||!Objects.equals(selected(source),slot))return;
                    if(pairs.equals(Identity.sample(cm,source)))record(a,slot,source,result);
                });
            });
        }
    }
    // AI and UI use the same Android document picker; no credentials or file path in tool inputs.
    @SuppressWarnings("unchecked")
    void chooseDocument(Runnable finished){
        if(!(a instanceof ActivityResultRegistryOwner))throw new UnsupportedOperationException();
        ActivityResultLauncher<String[]>[] slot=new ActivityResultLauncher[1];
        ActivityResultRegistryOwner owner=(ActivityResultRegistryOwner)a;
        slot[0]=owner.getActivityResultRegistry().register("yunx-document-"+UUID.randomUUID(),new ActivityResultContracts.OpenDocument(),uri->{
            if(slot[0]!=null)slot[0].unregister();
            if(uri==null||a.isDestroyed()||a.isFinishing()){finished.run();return;}
            try{importDocument(uri.toString(),finished);}
            catch(RuntimeException|LinkageError e){finished.run();note("无法打开所选备份，原登录未更改。");}
        });
        try{slot[0].launch(new String[]{"*/*"});}
        catch(RuntimeException|LinkageError e){slot[0].unregister();throw e;}
    }
    // Only the user's selected encrypted .yunx document is read; never ask for a prior export.
    private void importDocument(String selected,Runnable finished){
        Uri uri=Uri.parse(selected);
        if(!"content".equals(uri.getScheme())||uri.getAuthority()==null){finished.run();note("请选择 YunX 加密 .yunx 文件。");return;}
        long generation=generation();
        new Thread(()->{
            byte[] data=null;
            try(InputStream in=a.getContentResolver().openInputStream(uri)){data=Portable.envelope(Portable.read(in,Portable.LIMIT));}
            catch(IOException|RuntimeException ignored){}
            byte[] payload=data;
            a.runOnUiThread(()->{
                if(a.isDestroyed()||a.isFinishing()||generation!=generation()){finished.run();return;}
                if(payload==null){finished.run();note("无法读取，或不是 YunX 加密 .yunx 备份。原登录未更改。");}
                else try { password(payload,finished); }
                catch(RuntimeException|LinkageError e){finished.run();if(!a.isDestroyed()&&!a.isFinishing())note("未能打开备份验证窗口。");}
            });
        },"yunx-open-document").start();
    }
    // Export only active provider sessions, not previous profiles or unrelated website credentials.
    private Map<String,Map<String,String>> collect(){
        Map<String,Map<String,String>> out=new LinkedHashMap<>();
        for(String source:PROVIDERS){
            String slot=selected(source);if(!exists(slot))continue;
            Map<String,String> p=Identity.sample(store.getProfile(slot).getCookieManager(),source);
            if(Identity.plausible(source,p))out.put(source,p);
        }
        return out;
    }
    // Use the official .yunx fields and V2 envelope; no plugin-specific session metadata is emitted.
    private String encodeOfficial(Map<String,Map<String,String>> local,char[] pass)throws Exception{
        JSONArray accounts=new JSONArray();long now=System.currentTimeMillis();
        for(Map.Entry<String,Map<String,String>> entry:local.entrySet()){
            String result=Identity.verify(entry.getKey(),entry.getValue());
            if(Identity.verified(result))accounts.put(new JSONObject().put("platform",entry.getKey()).put("nickname",result.substring(5))
                .put("cookie",Identity.header(entry.getValue())).put("updatedAt",now));
        }
        if(accounts.length()==0)return "";
        byte[] plain=new JSONObject().put("app","yunx_auth_backup").put("version",1).put("exportedAt",now).put("accounts",accounts)
            .toString().getBytes(StandardCharsets.UTF_8);
        try{
            String stamp=new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.ROOT).format(new Date());
            return Downloads.encrypted(a,Portable.seal(plain,pass),"yunx_auth_backup_"+stamp+".yunx");
        }finally{Arrays.fill(plain,(byte)0);}
    }
    private static final class Restored {
        final Map<String,Map<String,String>> cookies=new LinkedHashMap<>();
        final Map<String,String> names=new LinkedHashMap<>();
        final List<String> notes=new ArrayList<>();int other;
    }
    // Only fixed provider display labels may enter diagnostics, never archive-supplied strings.
    private static String providerName(String s){
        switch(s){
            case "quark":return "夸克";case "uc":return "UC";case "baidu":return "百度";case "pan115":return "115";
            case "xunlei":return "迅雷";case "c139":return "移动 139";case "pan123":return "123 云盘";
            case "guangya":return "光鸭";case "lanzou":return "蓝奏云";case "ilanzou":return "蓝奏优享";default:return "";
        }
    }
    // Decrypt only the user-selected file; discard unsupported accounts and never trust saved labels.
    private static Restored decodeOfficial(byte[] payload,char[] pass)throws Exception{
        byte[] plain=Portable.open(payload,pass);
        try{
            JSONObject root=new JSONObject(new String(plain,StandardCharsets.UTF_8));
            JSONArray list=root.optJSONArray("accounts");
            if(!"yunx_auth_backup".equals(root.optString("app"))||root.optInt("version")!=1||list==null||list.length()>256)throw new IOException();
            Restored out=new Restored();Set<String> seen=new HashSet<>();
            for(int i=0;i<list.length();i++){
                JSONObject item=list.optJSONObject(i);String source=item==null?"":item.optString("platform");
                String label=providerName(source);
                if(label.isEmpty()){out.other++;continue;}
                if(!seen.add(source)){out.other++;continue;}
                if(!Account.supported(source)){out.notes.add(label+"：此版本不支持从备份恢复");continue;}
                Map<String,String> pairs=Identity.parse(item.optString("cookie"));Identity.restrict(source,pairs);
                if(!Identity.plausible(source,pairs)){out.notes.add(label+"：备份中的会话字段不完整");continue;}
                String result=Identity.verify(source,pairs);
                if(!Identity.verified(result)){
                    out.notes.add(label+(result.equals("out")?"：官网不接受该会话，可能已过期":"：官网暂未返回有效核验结果"));continue;
                }
                out.cookies.put(source,pairs);out.names.put(source,result);
            }
            return out;
        }finally{Arrays.fill(plain,(byte)0);}
    }
    // Apply independently: absent, rejected or stale entries cannot replace any current session.
    private void applyOfficial(Map<String,String> previous,Restored item,long generation){
        if(generation!=generation())return;
        if(item.other>0)item.notes.add("另跳过 "+item.other+" 个其他或重复条目");
        if(item.cookies.isEmpty()){importReport(item,0);return;}
        int[] pending={item.cookies.size()}, updated={0};
        item.cookies.forEach((source,pairs)->install(source,previous.get(source),pairs,item.names.get(source),generation,ok->{
            if(ok)updated[0]++;
            item.notes.add(providerName(source)+(ok?"：已覆盖登录状态":"：核验通过，但未能写入网页档案"));
            if(--pending[0]==0&&!a.isDestroyed()&&!a.isFinishing()&&generation==generation())importReport(item,updated[0]);
        }));
    }
    // Report import outcome per platform, without showing any session credentials.
    private void importReport(Restored item,int updated){
        note((updated==0?"没有恢复会话，原登录未更改。":"已恢复 "+updated+" 个网盘，其他登录未更改。")
            +(item.notes.isEmpty()?"\n备份没有可用的受支持条目。":"\n\n"+String.join("\n",item.notes)));
    }
    // Load cookies into an isolated provider profile and promote only after all writes and flush succeed.
    private void install(String source,String previous,Map<String,String> pairs,String result,long generation,Consumer<Boolean> done){
        if(generation!=generation()||!Objects.equals(previous,selected(source))){done.accept(false);return;}
        final String slot;
        try{slot=stage();}catch(RuntimeException|LinkageError e){done.accept(false);return;}
        final CookieManager cm;
        try{cm=store.getProfile(slot).getCookieManager();}
        catch(RuntimeException|LinkageError e){discard(slot);done.accept(false);return;}
        List<String[]> writes=new ArrayList<>();
        pairs.forEach((key,value)->{
            String cookie=key+"="+value+"; Path=/; Secure; HttpOnly; Max-Age=604800";
            writes.add(new String[]{Identity.origin(source)+"/",cookie});
            if(source.equals("pan115"))writes.add(new String[]{"https://webapi.115.com/",cookie});
        });
        int[] remaining={writes.size()};boolean[] ok={true}, ended={false};
        java.util.function.Consumer<Boolean> finish=success->{
            if(ended[0])return;ended[0]=true;if(!success)discard(slot);done.accept(success);
        };
        // Some WebView versions may never deliver a write callback after a renderer exit.
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(()->finish.accept(false),10000);
        try{
            for(String[] entry:writes)cm.setCookie(entry[0],entry[1],success->{
                if(ended[0])return;
                if(!Boolean.TRUE.equals(success))ok[0]=false;
                if(--remaining[0]!=0)return;
                boolean applied=false;
                try{
                    if(ok[0]&&!a.isDestroyed()&&!a.isFinishing()&&generation==generation()&&pairs.equals(Identity.sample(cm,source))){
                        cm.flush();applied=promote(source,previous,slot,result,generation);
                    }
                }catch(RuntimeException|LinkageError ignored){}
                finish.accept(applied);
            });
        }catch(RuntimeException|LinkageError ignored){finish.accept(false);}
    }
    // Native input only; never route passwords through JS, settings, clipboard or logs.
    private EditText field(String label) {
        EditText v = new EditText(a);
        v.setHint(label); v.setSingleLine(true); v.setSaveEnabled(false);
        v.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        v.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        v.setFilters(new InputFilter[]{new InputFilter.LengthFilter(128)});
        return v;
    }
    private static char[] take(EditText field) {
        char[] p = new char[field.length()];
        field.getText().getChars(0,p.length,p,0); field.getText().clear();
        return p;
    }
    void password(byte[] payload,Runnable finished) {
        final boolean out = payload == null;
        LinearLayout box = new LinearLayout(a); box.setOrientation(LinearLayout.VERTICAL);
        int side = (int)(20*a.getResources().getDisplayMetrics().density); box.setPadding(side,0,side,0);
        EditText first = field(out ? "设档案密码（8–128 位）" : "输入导出时设置的密码"), again = field("再次输入");
        TextView info = new TextView(a);info.setText(out
            ? "导出能在云析原版导入的加密 .yunx。请妥善保管文件和密码。"
            : "仅覆盖备份中通过核验的夸克、UC、百度、115 和蓝奏云登录状态，其他网盘不变。");
        box.addView(info); box.addView(first); if (out) box.addView(again);
        AlertDialog dlg = new AlertDialog.Builder(a).setTitle(out?"加密导出 YunX .yunx":"导入 YunX .yunx")
            .setView(box).setPositiveButton(out ? "加密导出" : "验证密码",null).setNegativeButton("取消",null).create();
        dlg.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dlg.setOnDismissListener(d -> { first.getText().clear(); again.getText().clear(); finished.run(); });
        dlg.show();
        long generation=generation();
        Button go = dlg.getButton(-1);
        go.setOnClickListener(v -> {
            char[] pass = take(first), check = take(again);
            boolean match = !out || Arrays.equals(pass,check);
            Arrays.fill(check,'\0');
            if (!match || !Portable.validPassword(pass)) {
                Arrays.fill(pass,'\0'); info.setText(match ? "密码须为 8–128 位且不能全为空白" : "两次密码不一致，请重输"); return;
            }
            info.setText("正在处理，请稍候…"); go.setEnabled(false); first.setEnabled(false); again.setEnabled(false);
            dlg.getButton(-2).setEnabled(false); dlg.setCancelable(false);
            Map<String,String> previous=new HashMap<>();for(String source:PROVIDERS)previous.put(source,selected(source));
            final Map<String,Map<String,String>> local;
            try{local=out?collect():null;}
            catch(RuntimeException|LinkageError e){Arrays.fill(pass,(char)0);finish(dlg,()->note("未能读取当前登录状态，未导出。"));return;}
            new Thread(()->{
                try{
                    if(out){
                        String output=encodeOfficial(local,pass);
                        finish(dlg,()->note(output.isEmpty()?"没有通过核验的受支持会话，未导出。":"已导出兼容云析的加密备份：\n"+output));
                    }else{
                        Restored result=decodeOfficial(payload,pass);finish(dlg,()->applyOfficial(previous,result,generation));
                    }
                }catch(Exception e){
                    finish(dlg,()->note(out?"未完成导出，请检查存储权限和空间。":"密码不正确、文件损坏或格式不兼容。原登录未更改。"));
                }finally{Arrays.fill(pass,(char)0);}
            },"yunx-auth-backup").start();
        });
    }
    private void finish(AlertDialog dialog, Runnable next) {
        a.runOnUiThread(() -> {
            if (a.isDestroyed() || a.isFinishing() || !dialog.isShowing()) return;
            dialog.dismiss();
            try { next.run(); } catch (RuntimeException e) { note("请重新打开登录页确认状态。"); }
        });
    }
    private void note(String message) {
        new AlertDialog.Builder(a).setTitle("云析登录备份").setMessage(message).setPositiveButton("知道了",null).show();
    }
}