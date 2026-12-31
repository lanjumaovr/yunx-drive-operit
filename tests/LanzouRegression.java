// SPDX-License-Identifier: AGPL-3.0-only
package app.operit.yunx.login;

import org.json.JSONObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Android sandbox regression; no real credentials or authenticated requests. */
public final class LanzouRegression {
    public static String check() throws Exception {
        JSONObject out=new JSONObject();
        String privateFixture="<script>var request={url:'/doupload.php?uid=12345',data:{'vei':'fixture+/='}};</script>";
        out.put("authenticatedPage",Identity.verified(Identity.lanzouResult(200,null,privateFixture)));
        out.put("noIdentityInResult","name:".equals(Identity.lanzouResult(200,null,privateFixture)));
        out.put("publicPageNotVerified",Identity.lanzouResult(200,null,"<title>蓝奏云</title><a href='/account.php?action=login'>登录</a>").isEmpty());
        out.put("missingParameterNotVerified",Identity.lanzouResult(200,null,"<script>var x='/doupload.php?uid=12345';</script>").isEmpty());
        out.put("loginRedirectIsSignedOut","out".equals(Identity.lanzouResult(302,"/acc.php","")));
        out.put("offsiteRedirectNotAccepted",Identity.lanzouResult(302,"https://accounts.woozooo.com.example.org/accounts.php","").isEmpty());
        out.put("temporaryErrorNotSignedOut",Identity.lanzouResult(503,null,"").isEmpty());
        Map<String,String> pairs=Identity.parse("ylogin=fixture; phpdisk_info=fixture; unrelated=fixture");
        Identity.restrict("lanzou",pairs);
        out.put("firstPartyFieldsOnly",Account.supported("lanzou")&&Identity.plausible("lanzou",pairs)&&pairs.size()==2);
        out.put("mobileStillWebOnly",!Account.supported("mobile"));
        char[] password="fixture-password-only".toCharArray();
        try{
            String json="{\"app\":\"yunx_auth_backup\",\"version\":1,\"accounts\":[{\"platform\":\"lanzou\",\"cookie\":\"ylogin=fixture\"},{\"platform\":\"pan123\",\"accessToken\":\"fixture\"}]}";
            byte[] payload=Portable.envelope(Portable.seal(json.getBytes(StandardCharsets.UTF_8),password));
            Method decode=Spaces.class.getDeclaredMethod("decodeOfficial",byte[].class,char[].class);
            decode.setAccessible(true); Object restored=decode.invoke(null,payload,password);
            Field notes=restored.getClass().getDeclaredField("notes"); notes.setAccessible(true);
            List<?> report=(List<?>)notes.get(restored);
            out.put("partialArchiveNotPromoted",report.size()==2&&report.contains("蓝奏云：备份中的会话字段不完整"));
            out.put("unsupportedExplicit",report.contains("123 云盘：此版本不支持从备份恢复"));
        }finally{Arrays.fill(password,'\0');}
        return out.toString();
    }
}