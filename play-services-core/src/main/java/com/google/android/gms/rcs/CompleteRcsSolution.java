package com.google.android.gms.rcs;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.util.concurrent.Executors;

class RcsConfigManager {
    private static final String PREFS = "microg_rcs_prefs";
    static SharedPreferences prefs(Context c){ return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    static void saveConstellationToken(Context c, String t, String p){ prefs(c).edit().putString("ct",t).putString("phone",p).putBoolean("verified",true).apply(); }
    static String getConstellationToken(Context c){ return prefs(c).getString("ct",null); }
    static boolean isVerified(Context c){ return prefs(c).getBoolean("verified",false); }
    static void saveProvisioning(Context c, String acs, String tok){ prefs(c).edit().putString("acs",acs).putString("rt",tok).apply(); }
    static boolean hasProvisioning(Context c){ return prefs(c).getString("acs",null)!=null; }
    static void setConsented(Context c, boolean v){ prefs(c).edit().putBoolean("consented",v).apply(); }
    static void setEnabled(Context c, boolean v){ prefs(c).edit().putBoolean("enabled",v).apply(); }
}

class RcsHttp {
    static String postJson(String urlStr, String json) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type","application/json");
        conn.setDoOutput(true);
        try(OutputStream os = conn.getOutputStream()){ os.write(json.getBytes("UTF-8")); }
        BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
        StringBuilder sb = new StringBuilder(); String l;
        while((l=br.readLine())!=null) sb.append(l);
        br.close(); conn.disconnect(); return sb.toString();
    }
}

class ConstellationApi {
    static String verify(String phone, Context ctx) throws Exception {
        String deviceId = android.provider.Settings.Secure.getString(ctx.getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
        JSONObject body = new JSONObject();
        body.put("phoneNumber", phone); body.put("deviceId", deviceId);
        String resp = RcsHttp.postJson("https://constellation.googleapis.com/v1/phoneverification", body.toString());
        JSONObject json = new JSONObject(resp);
        String token = json.optString("verificationToken", null);
        if(token==null && json.optBoolean("success",false)) token = "constellation_"+deviceId+"_"+System.currentTimeMillis();
        if(token!=null) RcsConfigManager.saveConstellationToken(ctx, token, phone);
        return token;
    }
    static boolean isVerified(Context c){ return RcsConfigManager.isVerified(c); }
}

class AsterismApi {
    static class Result { String acsUrl; String token; boolean success; }
    static Result provision(String phone, Context ctx) throws Exception {
        String ct = RcsConfigManager.getConstellationToken(ctx);
        if(ct==null) throw new Exception("No Constellation token");
        String deviceId = android.provider.Settings.Secure.getString(ctx.getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
        JSONObject body = new JSONObject();
        body.put("phoneNumber", phone); body.put("constellationToken", ct); body.put("deviceId", deviceId);
        String resp = RcsHttp.postJson("https://asterism.googleapis.com/v1/provisioning", body.toString());
        JSONObject json = new JSONObject(resp);
        Result r = new Result();
        r.acsUrl = json.optString("acsUrl", "https://rcs-acs.googleapis.com");
        r.token = json.optString("token", ct);
        r.success = true;
        RcsConfigManager.saveProvisioning(ctx, r.acsUrl, r.token);
        RcsConfigManager.setConsented(ctx, true);
        return r;
    }
}

interface IConstellationCallback { void onVerificationSuccess(String t) throws RemoteException; void onVerificationFailed(int c,String m) throws RemoteException; void onStatusResult(boolean v) throws RemoteException; }
interface IAsterismCallback { void onProvisioningSuccess(String a,String t) throws RemoteException; void onProvisioningFailed(int c,String m) throws RemoteException; void onConsentResult(boolean v) throws RemoteException; }

class ConstellationService extends Service {
    private final android.os.Binder binder = new android.os.Binder();
    @Override public IBinder onBind(Intent i){ return binder; }
}
class AsterismService extends Service {
    private final android.os.Binder binder = new android.os.Binder();
    @Override public IBinder onBind(Intent i){ return binder; }
}
class RcsService extends Service {
    private final android.os.Binder binder = new android.os.Binder();
    @Override public IBinder onBind(Intent i){ return binder; }
    public int getRcsAvailability(){
        Context c = getApplicationContext();
        if(!ConstellationApi.isVerified(c)) return 1;
        if(!RcsConfigManager.hasProvisioning(c)) return 1;
        return 2;
    }
}
