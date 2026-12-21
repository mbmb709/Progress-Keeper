package ro.panousolar.app;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.biometrics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.time.temporal.*;
import java.util.*;
import java.util.concurrent.*;

public class Main extends Activity {
    private static final int INK=0xff14352f, GREEN=0xff146953, MUTED=0xff49635b, PAPER=0xfff0f5f0;
    private static final int AUTH=BiometricManager.Authenticators.BIOMETRIC_STRONG | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
    private static final Locale RO=Locale.forLanguageTag("ro-RO");
    private static final ZoneId ZONE=ZoneId.of("Europe/Bucharest");
    private SharedPreferences prefs;
    private LinearLayout page;
    private boolean open, busy, foreground;
    private String status="";
    private CancellationSignal signal;
    private AlertDialog activeDialog;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LocalDate today(){return LocalDate.now(ZONE);}
    private JSONObject json(String key){try{return new JSONObject(prefs.getString(key,"{}"));}catch(Exception e){return new JSONObject();}}
    public void onCreate(Bundle b){super.onCreate(b); getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(INK); prefs=getSharedPreferences("solar",MODE_PRIVATE);}
    protected void onStart(){super.onStart();foreground=true; if(prefs.getBoolean("lock",false)){locked();prompt(false);}else{open=true;home();}}
    protected void onStop(){foreground=false;if(activeDialog!=null)activeDialog.dismiss();if(signal!=null) signal.cancel(); if(prefs.getBoolean("lock",false)){open=false;locked();} super.onStop();}
    protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
    int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    void pad(View v,int n){v.setPadding(dp(n),dp(n),dp(n),dp(n));}
    void screen(){ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(PAPER);
        page=new LinearLayout(this);page.setOrientation(1);pad(page,18);scroll.addView(page);setContentView(scroll);}
    TextView text(LinearLayout l,String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(size);t.setPadding(0,dp(3),0,dp(3));
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);l.addView(t);return t;}
    LinearLayout card(String title){LinearLayout c=new LinearLayout(this);c.setOrientation(1);pad(c,16);
        GradientDrawable bg=new GradientDrawable();bg.setCornerRadius(dp(18));bg.setColor(Color.WHITE);c.setBackground(bg);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(12);page.addView(c,lp);
        text(c,title,18,INK,true);return c;}
    Button button(LinearLayout l,String name,Runnable action){Button b=new Button(this);b.setText(name);b.setAllCaps(false);b.setTextColor(GREEN);b.setOnClickListener(v->action.run());l.addView(b);return b;}
    String fmt(double v){return String.format(RO,"%,.2f",v);}
    String str(JSONObject j,String key,double scale,String unit){double v=j.optDouble(key);return Double.isFinite(v)?fmt(v*scale)+" "+unit:"—";}
    void locked(){screen();text(page,"Panou Solar",31,INK,true);button(page,"Deblochează panoul",()->prompt(false));}
    void prompt(boolean enabling){
        if(signal!=null || !foreground)return;
        BiometricManager bm=getSystemService(BiometricManager.class);
        if(bm.canAuthenticate(AUTH)!=BiometricManager.BIOMETRIC_SUCCESS){toast("Configurează amprenta sau blocarea ecranului în Android.");return;}
        signal=new CancellationSignal();
        new BiometricPrompt.Builder(this).setTitle("Deblochează Panou Solar").setSubtitle("Confirmă identitatea pe telefon")
        .setAllowedAuthenticators(AUTH).build().authenticate(signal,getMainExecutor(),new BiometricPrompt.AuthenticationCallback(){
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result){signal=null;if(!foreground)return;
                if(enabling)prefs.edit().putBoolean("lock",true).apply();open=true;home();}
            public void onAuthenticationError(int code,CharSequence msg){signal=null;if(foreground)toast(msg.toString());}
        });
    }
    void toast(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    void home(){if(!open || !foreground)return; screen();
        text(page,"Panou Solar",32,INK,true); text(page,prefs.contains("station")?"Centrala "+prefs.getLong("station",0):"Monitorizare fotovoltaică",16,MUTED,false);
        JSONObject snap=json("snapshot");
        LinearLayout live=card("Ultima măsurătoare");
        text(live,str(snap,"generationPower",.001,"kW")+"  ·  Producție",27,GREEN,true);
        text(live,"Consum    "+str(snap,"consumptionPower",.001,"kW"),18,INK,false);
        text(live,"Baterie    "+str(snap,"batterySOC",1,"%"),18,INK,false);
        text(live,"Export    "+str(snap,"gridPower",.001,"kW"),18,INK,false);
        if(!snap.isNull("lastUpdateTime"))text(live,snap.optString("lastUpdateTime"),14,MUTED,false);
        else if(prefs.contains("synced"))text(live,"Citit la "+prefs.getString("synced",""),14,MUTED,false);
        if(!status.isEmpty())text(page,status,15,MUTED,false);
        button(page,busy?"Se sincronizează…":prefs.contains("session")?"Actualizează datele":"Conectează Deye Cloud",()->{if(prefs.contains("session"))sync();else connect();}).setEnabled(!busy);
        boolean cloud=prefs.contains("session");
        if(!cloud)button(page,"Introdu o zi manual",this::manual);
        JSONObject rows=json(cloud?"days":"manual");LocalDate end=today();LocalDate start=LocalDate.parse(prefs.getString("since",end.withDayOfMonth(1).toString()));
        if(!cloud && rows.length()>0){
            for(Iterator<String> it=rows.keys();it.hasNext();){LocalDate d=LocalDate.parse(it.next());if(d.isBefore(start))start=d;}
            text(page,"Istoric introdus manual",15,MUTED,true);
        }
        report("Astăzi",end,end,rows);report("Săptămâna aceasta",end.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),end,rows);
        report("Luna aceasta",end.withDayOfMonth(1),end,rows);report("Total din "+start,start,end,rows);
        text(page,"Economia este estimată din consum minus energia cumpărată. Încărcarea bateriei din rețea poate influența estimarea. Tarifele curente se aplică întregii perioade.",14,MUTED,false);
        button(page,"Tarife și perioadă",this::settings).setEnabled(!busy);
        button(page,prefs.getBoolean("lock",false)?"Blocare biometrică activă":"Activează blocarea biometrică",()->prompt(true)).setEnabled(!prefs.getBoolean("lock",false));
        if(prefs.contains("session"))button(page,"Reconectează contul",this::connect).setEnabled(!busy);
    }
    void report(String title,LocalDate a,LocalDate b,JSONObject rows){
        LinearLayout c=card(title); double sold=0,saved=0;int ns=0,nh=0;
        for(Iterator<String> it=rows.keys();it.hasNext();){String k=it.next();LocalDate dt=LocalDate.parse(k);if(dt.isBefore(a)||dt.isAfter(b))continue;
            JSONObject r=rows.optJSONObject(k);double grid=r.optDouble("gridValue"),load=r.optDouble("consumptionValue"),buy=r.optDouble("purchaseValue");
            if(Double.isFinite(grid)&&grid>=0){sold+=grid;ns++;}if(Double.isFinite(load)&&Double.isFinite(buy)&&load>=0&&buy>=0){saved+=Math.max(0,load-buy);nh++;}}
        double income=sold*rate("sell",.70),economy=saved*rate("buy",1.60);
        int expected=(int)ChronoUnit.DAYS.between(a,b)+1;
        text(c,(nh>0&&ns>0?fmt(income+economy)+" lei":"—")+"  ·  beneficiu estimat",21,GREEN,true);
        text(c,"Vânzare    "+(ns>0?fmt(income)+" lei":"—")+"     ·     Economie    "+(nh>0?fmt(economy)+" lei":"—"),16,INK,false);
        if(ns!=expected || nh!=expected)text(c,"Acoperire din "+expected+" zile: vânzare "+ns+", economie "+nh+".",13,MUTED,false);
    }
    double rate(String k,double def){return Double.parseDouble(prefs.getString(k,String.valueOf(def)));}
    EditText field(LinearLayout form,String label,String val,int type){
        text(form,label,15,INK,true);EditText e=new EditText(this);e.setSingleLine();e.setInputType(type);e.setText(val);e.setTextColor(INK);form.addView(e);return e;}
    LinearLayout form(){LinearLayout f=new LinearLayout(this);f.setOrientation(1);pad(f,16);return f;}
    void dialog(String title,LinearLayout f,Runnable submit){
        ScrollView s=new ScrollView(this);s.addView(f);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(title).setView(s).setNegativeButton("Renunță",null).setPositiveButton("Continuă",null).create();
        activeDialog=d;d.setOnDismissListener(ignored->{if(activeDialog==d)activeDialog=null;});d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);d.show();
        d.getButton(-1).setOnClickListener(v->{try{submit.run();d.dismiss();}catch(RuntimeException ex){toast(ex.getMessage());}});
    }
    void manual(){
        LinearLayout form=form();
        EditText date=field(form,"Data · AAAA-LL-ZZ",today().toString(),1);
        EditText sell=field(form,"Energie injectată · kWh","",8194);
        EditText self=field(form,"Energie solară folosită acasă · kWh","",8194);
        text(form,"Introdu totalurile zilei. O nouă salvare pentru aceeași dată actualizează valorile.",14,MUTED,false);
        dialog("Înregistrare zilnică",form,()->{
            try {
                LocalDate d=LocalDate.parse(value(date));
                double g=Double.parseDouble(value(sell).replace(',','.')),h=Double.parseDouble(value(self).replace(',','.'));
                if(d.isAfter(today())||d.getYear()<2000||g<0||h<0||!Double.isFinite(g)||!Double.isFinite(h))throw new Exception();
                JSONObject values=json("manual");
                values.put(d.toString(),new JSONObject().put("gridValue",g).put("consumptionValue",h).put("purchaseValue",0));
                prefs.edit().putString("manual",values.toString()).apply();home();
            } catch(Exception e){throw new IllegalArgumentException("Verifică data și cele două valori în kWh.");}
        });
    }
    void settings(){
        LinearLayout f=form();EditText sell=field(f,"Vânzare · lei/kWh",prefs.getString("sell","0.70"),8194);
        EditText buy=field(f,"Cumpărare · lei/kWh",prefs.getString("buy","1.60"),8194);
        EditText date=field(f,"Prima zi a centralei · AAAA-LL-ZZ",prefs.getString("since",today().withDayOfMonth(1).toString()),1);
        dialog("Tarife și istoric",f,()->{
            try{double v=Double.parseDouble(value(sell).replace(',','.')),p=Double.parseDouble(value(buy).replace(',','.'));
                LocalDate start=LocalDate.parse(value(date));if(!Double.isFinite(v)||!Double.isFinite(p)||v<0||p<0||start.isAfter(today())||start.getYear()<2000)throw new Exception();
                prefs.edit().putString("sell",String.valueOf(v)).putString("buy",String.valueOf(p)).putString("since",start.toString()).apply();
            }catch(Exception e){throw new IllegalArgumentException("Verifică tarifele și data de început.");}
            if(prefs.contains("session"))sync();else home();
        });
    }
    String value(EditText e){return e.getText().toString().trim();}
    void connect(){LinearLayout f=form();text(f,"Cont Deye OpenAPI · Europa. Introdu datele direct pe telefon. Parola și AppSecret sunt folosite doar pentru obținerea sesiunii.",15,MUTED,false);
        button(f,"Deschide portalul Deye",()->startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://developer.deyecloud.com/"))));
        EditText id=field(f,"App ID","",1),secret=field(f,"App Secret","",129),email=field(f,"E-mail Deye","",33),pw=field(f,"Parola Deye","",129),station=field(f,"Station ID · opțional pentru o singură centrală",prefs.contains("station")?String.valueOf(prefs.getLong("station",0)):"",2);
        dialog("Conectare Deye Cloud",f,()->{
            String app=value(id),key=value(secret),mail=value(email),pass=pw.getText().toString();
            long selected;try{selected=value(station).isEmpty()?0:Long.parseLong(value(station));if(selected<0)throw new Exception();}catch(Exception ex){throw new IllegalArgumentException("Introdu ID-ul numeric al centralei.");}
            if(app.isEmpty()||key.isEmpty()||mail.isEmpty()||pass.isEmpty())throw new IllegalArgumentException("Completează toate câmpurile.");
            run("Se conectează la Deye…",()->{
                String tok=Cloud.login(app,key,mail,pass);
                long sid=selected;LocalDate initial=today().withDayOfMonth(1);
                if(selected==0){
                    JSONObject list=Cloud.post("/station/list",new JSONObject().put("page",1).put("size",2),tok);
                    JSONArray stations=list.getJSONArray("stationList");
                    if(stations.length()==0)throw new Exception("Contul OpenAPI nu are acces la nicio centrală.");
                    if(stations.length()>1||list.optInt("total")>1)throw new Exception("Sunt mai multe centrale. Reconectează cu Station ID.");
                    JSONObject stationInfo=stations.getJSONObject(0);sid=stationInfo.getLong("id");
                    String since=stationInfo.optString("startOperatingTime","");
                    if(since.length()>=10)try {LocalDate d=LocalDate.parse(since.substring(0,10));if(d.getYear()>=2000 && !d.isAfter(today()))initial=d;}catch(java.time.DateTimeException ignored){}
                }
                JSONObject snap=latest(tok,sid);
                SharedPreferences.Editor ed=prefs.edit();
                if(prefs.getLong("station",0)!=sid) ed.remove("days").putString("since",initial.toString());
                ed.putString("session",Cloud.seal(tok)).putLong("station",sid).putString("snapshot",snap.toString()).apply();
                history(tok,sid);
            });
        });
    }
    interface Job{void execute() throws Exception;}
    void run(String message,Job job){if(busy)return;busy=true;status=message;home();worker.execute(()->{
        String result;try{job.execute();result="Sincronizare încheiată.";}catch(Exception e){result="Sincronizare întreruptă. "+(e.getMessage()==null?"Verifică accesul la Deye.":e.getMessage());}
        final String msg=result;runOnUiThread(()->{busy=false;status=msg;if(!isDestroyed())home();});});}
    JSONObject latest(String tok,long sid)throws Exception{
        return Cloud.post("/station/latest",new JSONObject().put("stationId",sid),tok);
    }
    void sync(){run("Se citesc măsurătorile…",()->{
        String tok=Cloud.unseal(prefs.getString("session",""));long sid=prefs.getLong("station",0);
        JSONObject snap=latest(tok,sid);
        prefs.edit().putString("snapshot",snap.toString()).putString("synced",ZonedDateTime.now(ZONE).toLocalTime().withNano(0).toString()).apply(); history(tok,sid);
    });}
    void history(String token,long sid)throws Exception{
        LocalDate end=today(),start=LocalDate.parse(prefs.getString("since",end.withDayOfMonth(1).toString()));JSONObject rows=json("days");
        for(LocalDate last=end;!last.isBefore(start);){
            LocalDate first=last.withDayOfMonth(1);if(first.isBefore(start))first=start;
            boolean fetch=!last.isBefore(end.minusDays(1));
            for(LocalDate d=first;!fetch&&!d.isAfter(last);d=d.plusDays(1)) fetch=!rows.has(d.toString());
            if(fetch){
                JSONObject req=new JSONObject().put("stationId",sid).put("granularity",2).put("startAt",first.toString()).put("endAt",last.toString());
                JSONArray items=Cloud.post("/station/history",req,token).getJSONArray("stationDataItems");
                for(int i=0;i<items.length();i++){JSONObject row=items.getJSONObject(i);LocalDate date=Cloud.day(row,first);if(!date.isBefore(first)&&!date.isAfter(last))rows.put(date.toString(),row);}
                prefs.edit().putString("days",rows.toString()).apply();
            }
            last=first.minusDays(1);if(Thread.currentThread().isInterrupted())throw new InterruptedException();
        }
    }
}
