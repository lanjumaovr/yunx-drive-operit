// SPDX-License-Identifier: AGPL-3.0-only
// 2026-12-31: Java implementation of YunX backup compatibility; see NOTICE.md.
// v1.3: interoperability with YunX AuthCrypto's authenticated backup envelope.
package app.operit.yunx.login;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

final class Portable {
    static final int LIMIT=1024*1024;
    private static final byte[] V2="YUNX_AUTH_V2".getBytes(StandardCharsets.US_ASCII), V1="YUNX_AUTH_V1".getBytes(StandardCharsets.US_ASCII);
    private static final SecureRandom RANDOM=new SecureRandom();
    // Bound allocations when reading a user-selected document or an identity response.
    static byte[] read(InputStream in,int cap) throws IOException {
        if(in==null)throw new IOException();
        ByteArrayOutputStream out=new ByteArrayOutputStream(); byte[] buf=new byte[8192];
        int n; while((n=in.read(buf))!=-1){if(out.size()+n>cap)throw new IOException();out.write(buf,0,n);}
        return out.toByteArray();
    }
    // Honor the official nonblank minimum while bounding the native password input.
    static boolean validPassword(char[] pass){
        if(pass==null||pass.length<8||pass.length>128)return false;
        for(char c:pass)if(!Character.isWhitespace(c)&&!Character.isSpaceChar(c))return true;
        return false;
    }
    // Preflight encrypted format before requesting the user's password.
    static byte[] envelope(byte[] text) {
        byte[] raw=Base64.getDecoder().decode(new String(text,StandardCharsets.US_ASCII).replaceAll("[\\t\\r\\n ]",""));
        if(version(raw)==0)throw new IllegalArgumentException(); return raw;
    }
    private static int version(byte[] raw) {
        if(raw==null||raw.length<V2.length+44||raw.length>LIMIT)return 0;
        byte[] head=Arrays.copyOf(raw,V2.length);
        return Arrays.equals(head,V2)?2:Arrays.equals(head,V1)?1:0;
    }
    // Use the published format's standard parameters, never bypass GCM authentication.
    private static byte[] crypt(int mode,byte[] data,char[] pass,byte[] salt,byte[] iv,int v) throws GeneralSecurityException {
        PBEKeySpec spec=new PBEKeySpec(pass,salt,v==2?210000:10000,256); byte[] key=null;
        try {
            key=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv)); return c.doFinal(data);
        } finally {spec.clearPassword();if(key!=null)Arrays.fill(key,(byte)0);}
    }
    // Emit V2 with a new salt and nonce for each archive.
    static byte[] seal(byte[] json,char[] pass) throws GeneralSecurityException {
        byte[] salt=new byte[16],iv=new byte[12]; RANDOM.nextBytes(salt);RANDOM.nextBytes(iv);
        byte[] cipher=crypt(Cipher.ENCRYPT_MODE,json,pass,salt,iv,2);
        return Base64.getEncoder().encode(ByteBuffer.allocate(V2.length+28+cipher.length).put(V2).put(salt).put(iv).put(cipher).array());
    }
    // Read V1/V2 from the user's file with the provided password.
    static byte[] open(byte[] raw,char[] pass) throws GeneralSecurityException {
        int v=version(raw); if(v==0)throw new GeneralSecurityException();
        ByteBuffer b=ByteBuffer.wrap(raw);b.position(V2.length);
        byte[] salt=new byte[16],iv=new byte[12],cipher=new byte[b.remaining()-28];b.get(salt).get(iv).get(cipher);
        return crypt(Cipher.DECRYPT_MODE,cipher,pass,salt,iv,v);
    }
}
