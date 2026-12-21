package ro.panousolar.app;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;
import java.net.*;
import java.io.*;
import java.security.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.Locale;

final class Cloud {
    static JSONObject post(String path, JSONObject body, String token) throws Exception {
        URL url = new URL("https://eu1-developer.deyecloud.com/v1.0" + path);
        HttpsURLConnection c = (HttpsURLConnection) url.openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setConnectTimeout(15000); c.setReadTimeout(30000);
            c.setRequestProperty("Content-Type","application/json");
            if (token != null) c.setRequestProperty("Authorization","Bearer " + token);
            try (OutputStream out=c.getOutputStream()) { out.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
            int status=c.getResponseCode();
            if (status!=200) throw new IOException("Deye Cloud · HTTP " + status);
            StringBuilder result=new StringBuilder();
            try (BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream(),StandardCharsets.UTF_8))) {
                String line; while((line=r.readLine())!=null) result.append(line);
            }
            JSONObject j=new JSONObject(result.toString());
            if (!j.optBoolean("success",false)) throw new IOException("Deye " + j.optString("code") + " · " + j.optString("msg","Cerere respinsă"));
            return j;
        } finally { c.disconnect(); }
    }
    static String login(String id,String secret,String email,String password) throws Exception {
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(password.getBytes(StandardCharsets.UTF_8));
        StringBuilder hash=new StringBuilder();
        for(byte b:digest) hash.append(String.format(Locale.ROOT,"%02x",b&255));
        JSONObject data=new JSONObject().put("email",email).put("password",hash.toString()).put("appSecret",secret);
        return post("/account/token?appId="+URLEncoder.encode(id,"UTF-8"),data,null).getString("accessToken");
    }
    static String seal(String token) throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (!ks.containsAlias("deye-session")) {
            KeyGenerator gen=KeyGenerator.getInstance("AES","AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder("deye-session",KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build()); gen.generateKey();
        }
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,ks.getKey("deye-session",null));
        return Base64.encodeToString(c.getIV(),2)+"."+Base64.encodeToString(c.doFinal(token.getBytes(StandardCharsets.UTF_8)),2);
    }
    static String unseal(String encrypted) throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        String[] parts=encrypted.split("\\.");
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,ks.getKey("deye-session",null),new GCMParameterSpec(128,Base64.decode(parts[0],2)));
        return new String(c.doFinal(Base64.decode(parts[1],2)),StandardCharsets.UTF_8);
    }
    static LocalDate day(JSONObject row, LocalDate fallbackMonth) {
        int day=row.optInt("day");
        if(day>0 && day<=31) return LocalDate.of(row.optInt("year",fallbackMonth.getYear()),row.optInt("month",fallbackMonth.getMonthValue()),day);
        String t=row.optString("timeStamp","");
        if(t.matches("[0-9]{10,13}")) {
            long v=Long.parseLong(t); return Instant.ofEpochSecond(v>9999999999L?v/1000:v).atZone(ZoneId.of("Europe/Bucharest")).toLocalDate();
        }
        if(t.length()>=10) return LocalDate.parse(t.substring(0,10));
        throw new IllegalArgumentException("Data unei măsurători lipsește.");
    }
}
