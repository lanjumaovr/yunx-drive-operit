// SPDX-License-Identifier: AGPL-3.0-only
package app.operit.yunx.login;
import java.util.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import javax.crypto.*;
import javax.crypto.spec.*;

public final class PortableTest {
    // Independent interoperability fixture implementing the upstream envelope with the JCA primitives.
    static byte[] official(int mode,int variant,byte[] input,char[] pass,byte[] salt,byte[] iv)throws Exception {
        PBEKeySpec spec=new PBEKeySpec(pass,salt,variant==2?210000:10000,256);
        try{
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode,new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(),"AES"),new GCMParameterSpec(128,iv));
            return cipher.doFinal(input);
        }finally{spec.clearPassword();}
    }
    public static void main(String[] args)throws Exception {
        // Include every interoperable platform and the same four per-account fields as the official importer.
        StringJoiner accounts=new StringJoiner(",","[","]");
        for(String platform:new String[]{"quark","uc","baidu","pan115"}){
            accounts.add("{\"platform\":\""+platform+"\",\"cookie\":\"fixture=not-a-real-session\",\"nickname\":\"测试昵称\",\"updatedAt\":1}");
        }
        byte[] json=("{\"app\":\"yunx_auth_backup\",\"version\":1,\"exportedAt\":1,\"accounts\":"+accounts+"}").getBytes(StandardCharsets.UTF_8);
        char[] pass="Synthetic-仅测试-92".toCharArray();
        for(int v:new int[]{1,2}) {
            byte[] salt=new byte[16],iv=new byte[12];new Random(30+v).nextBytes(salt);new Random(90+v).nextBytes(iv);
            byte[] encrypted=official(Cipher.ENCRYPT_MODE,v,json,pass,salt,iv);
            byte[] file=Base64.getEncoder().encode(ByteBuffer.allocate(40+encrypted.length).put(("YUNX_AUTH_V"+v).getBytes(StandardCharsets.US_ASCII)).put(salt).put(iv).put(encrypted).array());
            byte[] raw=Portable.envelope(file);
            if(!Arrays.equals(json,Portable.open(raw,pass)))throw new AssertionError("official -> plugin");
            try{Portable.open(raw,"wrong-password".toCharArray());throw new AssertionError("wrong password accepted");}catch(AEADBadTagException expected){}
            raw[raw.length-1]^=1;
            try{Portable.open(raw,pass);throw new AssertionError("tampered payload accepted");}catch(AEADBadTagException expected){}
        }
        ByteBuffer b=ByteBuffer.wrap(Base64.getDecoder().decode(Portable.seal(json,pass)));byte[] tag=new byte[12],salt=new byte[16],iv=new byte[12];
        b.get(tag).get(salt).get(iv);byte[] cipher=new byte[b.remaining()];b.get(cipher);
        if(!"YUNX_AUTH_V2".equals(new String(tag,StandardCharsets.US_ASCII))||!Arrays.equals(json,official(Cipher.DECRYPT_MODE,2,cipher,pass,salt,iv)))throw new AssertionError("plugin -> official");
        try{Portable.read(new java.io.ByteArrayInputStream(new byte[513]),512);throw new AssertionError("oversize accepted");}catch(java.io.IOException expected){}
        System.out.println("PASS: YunX V1/V2 import, V2 export, invalid password, integrity and size cap (synthetic fixtures)");
    }
}