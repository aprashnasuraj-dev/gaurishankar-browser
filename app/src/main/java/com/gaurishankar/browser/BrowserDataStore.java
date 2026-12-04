package com.gaurishankar.browser;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Small local-first store used until the Room/Keystore data module is provisioned. */
public final class BrowserDataStore {
    public enum Mode { FULL, BALANCED, LITE, TEXT }
    public static final class Tab {
        public final String id, url, title, mode;
        public final boolean privateTab;
        Tab(String id, String url, String title, String mode, boolean privateTab) { this.id=id; this.url=url; this.title=title; this.mode=mode; this.privateTab=privateTab; }
    }
    private final SharedPreferences prefs;
    private static final String TABS = "tabs";
    private static final String HISTORY = "history";
    private static final String BOOKMARKS = "bookmarks";
    private static final String NOTES = "notes";

    public BrowserDataStore(Context context) { prefs = context.getApplicationContext().getSharedPreferences("gaurishankar_browser_state", Context.MODE_PRIVATE); }

    public synchronized Tab addTab(String url, boolean privateTab) {
        Tab tab = new Tab(UUID.randomUUID().toString(), url == null ? "about:blank" : url, "New tab", Mode.BALANCED.name(), privateTab);
        if (!privateTab) {
            JSONArray all = read(TABS); all.put(toJson(tab)); write(TABS, all);
        }
        return tab;
    }
    public synchronized List<Tab> tabs() { return parse(read(TABS)); }
    public synchronized void closeTab(String id) { JSONArray out = new JSONArray(); for (Tab t: parse(read(TABS))) if (!t.id.equals(id)) out.put(toJson(t)); write(TABS,out); }
    public synchronized void recordVisit(String url, String title) { if (url == null || url.startsWith("about:") || url.startsWith("data:")) return; JSONArray a=read(HISTORY); JSONObject o=new JSONObject(); try{o.put("url",url);o.put("title",title==null?"":title);o.put("at",System.currentTimeMillis());}catch(Exception ignored){} a.put(o); while(a.length()>500) a.remove(0); write(HISTORY,a); }
    public synchronized List<String> history(String query) { String q=query==null?"":query.toLowerCase(); List<String> out=new ArrayList<>(); JSONArray a=read(HISTORY); for(int i=a.length()-1;i>=0;i--){JSONObject o=a.optJSONObject(i); if(o==null)continue; String u=o.optString("url"); String t=o.optString("title"); if(q.isEmpty()||u.toLowerCase().contains(q)||t.toLowerCase().contains(q))out.add(u);} return out; }
    public synchronized void clearHistory() { write(HISTORY,new JSONArray()); }
    public synchronized void addBookmark(String url,String title,String folder) { JSONArray a=read(BOOKMARKS); JSONObject o=new JSONObject(); try{o.put("url",url);o.put("title",title==null?"":title);o.put("folder",folder==null?"":folder);o.put("at",System.currentTimeMillis());}catch(Exception ignored){} a.put(o); write(BOOKMARKS,a); }
    public synchronized JSONArray bookmarks() { return read(BOOKMARKS); }
    public synchronized boolean writeEvidenceNote(String quote,String source,String anchor) { if(quote==null||quote.trim().isEmpty()||source==null||source.trim().isEmpty())return false; JSONObject o=new JSONObject(); try{o.put("id",UUID.randomUUID().toString());o.put("quote",quote);o.put("source",source);o.put("anchor",anchor==null?"":anchor);o.put("capturedAt",System.currentTimeMillis());}catch(Exception ignored){return false;} JSONArray a=read(NOTES);a.put(o);write(NOTES,a);return true; }
    public synchronized JSONArray evidenceNotes() { return read(NOTES); }
    public synchronized void clearPrivateSession() { /* private tabs are never written to this store */ }

    private JSONArray read(String key) { try{return new JSONArray(prefs.getString(key,"[]"));}catch(Exception e){return new JSONArray();} }
    private void write(String key, JSONArray value) { prefs.edit().putString(key,value.toString()).apply(); }
    private static JSONObject toJson(Tab t){JSONObject o=new JSONObject();try{o.put("id",t.id);o.put("url",t.url);o.put("title",t.title);o.put("mode",t.mode);o.put("private",t.privateTab);}catch(Exception ignored){}return o;}
    private static List<Tab> parse(JSONArray a){List<Tab> out=new ArrayList<>();for(int i=0;i<a.length();i++){JSONObject o=a.optJSONObject(i);if(o!=null)out.add(new Tab(o.optString("id"),o.optString("url","about:blank"),o.optString("title","New tab"),o.optString("mode",Mode.BALANCED.name()),o.optBoolean("private",false)));}return Collections.unmodifiableList(out);}
}
