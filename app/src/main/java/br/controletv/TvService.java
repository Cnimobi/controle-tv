package br.controletv;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import android.view.Display;
import android.view.KeyEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class TvService extends AccessibilityService {
    static volatile String status = "Ative o Controle TV em Acessibilidade.";
    private volatile Thread worker;
    private String secret;

    @Override protected void onServiceConnected() {
        SharedPreferences p = getSharedPreferences("tv", MODE_PRIVATE);
        secret = p.getString("secret", null);
        if (secret == null) {
            byte[] raw = new byte[32];
            new SecureRandom().nextBytes(raw);
            StringBuilder s = new StringBuilder();
            for (byte b : raw) s.append(String.format(Locale.ROOT, "%02x", b));
            secret = s.toString();
            p.edit().putString("secret", secret).apply();
        }
        Thread t = new Thread(this::loop, "controle-tv");
        worker = t;
        t.start();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
    @Override public void onDestroy() {
        Thread t = worker;
        worker = null;
        if (t != null) t.interrupt();
        status = "Ative o Controle TV em Acessibilidade.";
        super.onDestroy();
    }

    // ---------- conexao com o servidor ----------
    private void loop() {
        if (BuildConfig.SERVER_URL.isEmpty()) { status = "App gerado sem o endereço do servidor."; return; }
        status = "Conectando...";
        while (worker == Thread.currentThread()) {
            try {
                JSONObject r = http("poll", new JSONObject());
                if (!r.optBoolean("paired")) {
                    JSONObject reg = http("register", new JSONObject());
                    status = "Código para parear:\n\n" + reg.optString("code") + "\n\nDiga ao Claude: pareie a TV com esse código.";
                    Thread.sleep(4000);
                    continue;
                }
                status = "Conectada ao Claude.";
                JSONObject c = r.optJSONObject("command");
                if (c == null) continue;
                JSONObject out;
                try { out = run(c.getString("action"), c.getJSONObject("args")); }
                catch (InterruptedException e) { throw e; }
                catch (Exception e) { out = fail(e.getMessage() == null ? e.toString() : e.getMessage()); }
                out.put("id", c.getString("id"));
                http("result", out);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                status = "Sem conexão com o servidor. Tentando de novo...\n" + e.getMessage();
                try { Thread.sleep(5000); } catch (InterruptedException x) { return; }
            }
        }
    }
    private JSONObject http(String path, JSONObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BuildConfig.SERVER_URL + "/" + path).openConnection();
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(10000);
            c.setReadTimeout(35000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Authorization", "Bearer " + secret);
            c.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("Erro " + code);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
            return new JSONObject(o.toString("UTF-8"));
        } finally { c.disconnect(); }
    }
    private static JSONObject ok(String text) throws Exception { return new JSONObject().put("ok", true).put("text", text); }
    private static JSONObject fail(String text) throws Exception { return new JSONObject().put("ok", false).put("text", text); }

    // ---------- comandos ----------
    private JSONObject run(String action, JSONObject a) throws Exception {
        switch (action) {
            case "apps": return ok(String.join("\n", apps().keySet()));
            case "open": return open(a.getString("nome"));
            case "search": return search(a.getString("texto"), a.optString("onde", "tv"));
            case "screen": return screen();
            case "keys": return keys(a.getJSONArray("teclas"));
            case "type": return type(a.getString("texto"), a.optBoolean("enviar", true));
            case "click": return click(a.getString("texto"));
            case "volume": return volume(a);
            case "media": return media(a.getString("acao"));
            case "power": return power();
            default: return fail("Comando desconhecido: " + action);
        }
    }

    private Map<String, String> apps() {
        Map<String, String> m = new TreeMap<>();
        PackageManager pm = getPackageManager();
        for (String cat : new String[]{Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER})
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0))
                m.put(r.loadLabel(pm).toString(), r.activityInfo.packageName);
        return m;
    }
    private static String norm(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
            .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9+]", "");
    }
    /** Nome exato primeiro; depois o nome mais curto que contem o pedido. */
    private Map.Entry<String, String> findApp(String name) {
        String q = norm(name);
        if (q.isEmpty()) return null;
        Map.Entry<String, String> best = null;
        for (Map.Entry<String, String> e : apps().entrySet()) {
            String n = norm(e.getKey());
            if (n.equals(q)) return e;
            if (n.contains(q) && (best == null || e.getKey().length() < best.getKey().length())) best = e;
        }
        return best;
    }
    private JSONObject open(String name) throws Exception {
        Map.Entry<String, String> app = findApp(name);
        if (app == null) return fail("Não achei o app \"" + name + "\" na TV.");
        PackageManager pm = getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(app.getValue());
        if (i == null) i = pm.getLaunchIntentForPackage(app.getValue());
        if (i == null) return fail("Este app não pode ser aberto.");
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return ok("Pedi para abrir " + app.getKey() + ".");
    }
    private JSONObject search(String text, String where) throws Exception {
        Intent i;
        if (where.equals("youtube")) {
            i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(text)));
            i.setPackage("com.google.android.youtube.tv");
        } else {
            i = new Intent("android.search.action.GLOBAL_SEARCH").putExtra("query", text);
        }
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception e) { return fail("A busca direta não abriu. Abra a pesquisa pelas teclas e use digitar."); }
        return ok("Pesquisa enviada. Confira na tela.");
    }

    private JSONObject keys(JSONArray list) throws Exception {
        for (int n = 0; n < list.length(); n++) {
            String k = list.getString(n);
            if (!key(k)) return fail("A tecla " + k + " (posição " + (n + 1) + ") não funcionou aqui. As anteriores foram enviadas.");
            Thread.sleep(350);
        }
        return ok("Teclas enviadas.");
    }
    private boolean key(String k) {
        switch (k) {
            case "inicio": return performGlobalAction(GLOBAL_ACTION_HOME);
            case "voltar": return performGlobalAction(GLOBAL_ACTION_BACK);
            case "recentes": return performGlobalAction(GLOBAL_ACTION_RECENTS);
            case "cima": return dpad(GLOBAL_ACTION_DPAD_UP, View.FOCUS_UP);
            case "baixo": return dpad(GLOBAL_ACTION_DPAD_DOWN, View.FOCUS_DOWN);
            case "esquerda": return dpad(GLOBAL_ACTION_DPAD_LEFT, View.FOCUS_LEFT);
            case "direita": return dpad(GLOBAL_ACTION_DPAD_RIGHT, View.FOCUS_RIGHT);
            case "ok": return dpad(GLOBAL_ACTION_DPAD_CENTER, 0);
            default: return false;
        }
    }
    /** Android 13+ tem setas de verdade. Antes disso, move o foco pelos elementos da tela. */
    private boolean dpad(int global, int direction) {
        if (Build.VERSION.SDK_INT >= 33) return performGlobalAction(global);
        AccessibilityNodeInfo f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (f == null) return false;
        if (direction == 0) return clickNode(f);
        AccessibilityNodeInfo next = f.focusSearch(direction);
        return next != null && next.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
    }

    private JSONObject type(String text, boolean send) throws Exception {
        AccessibilityNodeInfo f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (f == null || !f.isEditable()) {
            f = null;
            for (AccessibilityNodeInfo n : nodes()) if (n.isEditable()) { f = n; break; }
        }
        if (f == null) return fail("Não há campo de texto acessível. Use o teclado da tela com as setas.");
        if (f.isPassword()) return fail("É um campo de senha: digite você mesmo na TV.");
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (!f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) return fail("O app não aceitou o texto.");
        if (!send) return ok("Texto digitado.");
        Thread.sleep(300);
        boolean sent = Build.VERSION.SDK_INT >= 30
            && f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
        return ok(sent ? "Texto digitado e enviado." : "Texto digitado, mas não confirmado. Confirme com ok ou clicando no botão de busca.");
    }

    private List<AccessibilityNodeInfo> nodes() {
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        for (AccessibilityWindowInfo w : getWindows()) if (w.getRoot() != null) all.add(w.getRoot());
        if (all.isEmpty() && getRootInActiveWindow() != null) all.add(getRootInActiveWindow());
        for (int i = 0; i < all.size() && all.size() < 1500; i++) {
            AccessibilityNodeInfo n = all.get(i);
            for (int c = 0; c < n.getChildCount(); c++) {
                AccessibilityNodeInfo k = n.getChild(c);
                if (k != null) all.add(k);
            }
        }
        return all;
    }
    private static String label(AccessibilityNodeInfo n) {
        if (n.isPassword()) return "[campo de senha]";
        CharSequence s = n.getText() != null && n.getText().length() > 0 ? n.getText() : n.getContentDescription();
        return s == null ? "" : s.toString().trim().replaceAll("\\s+", " ");
    }
    private static boolean clickNode(AccessibilityNodeInfo n) {
        for (int i = 0; n != null && i < 8; i++, n = n.getParent())
            if (n.isClickable()) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return false;
    }
    private JSONObject click(String text) throws Exception {
        String q = norm(text);
        if (q.isEmpty()) return fail("Texto vazio.");
        AccessibilityNodeInfo best = null;
        for (AccessibilityNodeInfo n : nodes()) {
            if (!n.isVisibleToUser()) continue;
            String l = norm(label(n));
            if (l.equals(q)) { best = n; break; }
            if (best == null && l.contains(q)) best = n;
        }
        if (best == null) return fail("Não achei \"" + text + "\" na tela.");
        return clickNode(best) ? ok("Cliquei em " + label(best) + ".") : fail("Achei o item, mas ele não aceita clique. Use as setas e ok.");
    }

    private JSONObject screen() throws Exception {
        StringBuilder s = new StringBuilder();
        int count = 0;
        for (AccessibilityNodeInfo n : nodes()) {
            String l = label(n);
            if (!n.isVisibleToUser() || (l.isEmpty() && !n.isFocused() && !n.isEditable())) continue;
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (l.length() > 120) l = l.substring(0, 120);
            s.append(n.isFocused() ? "[FOCO] " : "").append(n.isEditable() ? "[CAMPO] " : "").append(l)
                .append(" @").append(r.centerX()).append(',').append(r.centerY()).append('\n');
            if (++count >= 120) break;
        }
        JSONObject out = ok(count == 0 ? "O app não informa os textos da tela." : s.toString());
        String img = Build.VERSION.SDK_INT >= 30 ? screenshot() : null;
        if (img != null) out.put("image", img);
        return out;
    }
    private String screenshot() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        String[] res = new String[1];
        takeScreenshot(Display.DEFAULT_DISPLAY, Runnable::run, new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult r) {
                try (HardwareBuffer hb = r.getHardwareBuffer()) {
                    Bitmap hw = Bitmap.wrapHardwareBuffer(hb, r.getColorSpace());
                    if (hw == null) return;
                    Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
                    Bitmap small = Bitmap.createScaledBitmap(sw, 960, Math.max(1, 960 * sw.getHeight() / sw.getWidth()), true);
                    ByteArrayOutputStream o = new ByteArrayOutputStream();
                    small.compress(Bitmap.CompressFormat.JPEG, 60, o);
                    res[0] = Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
                } catch (RuntimeException ignored) {
                } finally { done.countDown(); }
            }
            @Override public void onFailure(int code) { done.countDown(); }
        });
        done.await(5, TimeUnit.SECONDS);
        return res[0];
    }

    private JSONObject volume(JSONObject a) throws Exception {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am.isVolumeFixed()) return fail("O volume é controlado por outro aparelho (soundbar ou receiver).");
        int st = AudioManager.STREAM_MUSIC, ui = AudioManager.FLAG_SHOW_UI, max = am.getStreamMaxVolume(st);
        switch (a.getString("acao")) {
            case "aumentar": am.adjustStreamVolume(st, AudioManager.ADJUST_RAISE, ui); break;
            case "diminuir": am.adjustStreamVolume(st, AudioManager.ADJUST_LOWER, ui); break;
            case "mudo": am.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, ui); break;
            case "som": am.adjustStreamVolume(st, AudioManager.ADJUST_UNMUTE, ui); break;
            case "definir": am.setStreamVolume(st, Math.round(max * Math.max(0, Math.min(100, a.getInt("nivel"))) / 100f), ui); break;
            default: return fail("Ação de volume desconhecida.");
        }
        return ok("Volume em " + (am.getStreamVolume(st) * 100 / max) + "%.");
    }
    /** Abre o menu de energia e escolhe desligar; se nao houver, tenta bloquear a tela. */
    private JSONObject power() throws Exception {
        if (performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)) {
            Thread.sleep(1500);
            for (String w : new String[]{"desligar", "poweroff", "standby", "espera", "telaapagada", "screenoff"}) {
                for (AccessibilityNodeInfo n : nodes()) {
                    String l = label(n);
                    if (n.isVisibleToUser() && norm(l).contains(w) && !norm(l).contains("reinic") && clickNode(n))
                        return ok("Escolhi \"" + l + "\" no menu de energia.");
                }
            }
            performGlobalAction(GLOBAL_ACTION_BACK);
        }
        if (Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN))
            return ok("Pedi para apagar a tela. Confira se a TV entrou em espera.");
        return fail("Esta TV não deixou o app desligar a tela.");
    }
    private JSONObject media(String action) throws Exception {
        int k;
        switch (action) {
            case "tocar": k = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "pausar": k = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "proximo": k = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "anterior": k = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            case "avancar": k = KeyEvent.KEYCODE_MEDIA_FAST_FORWARD; break;
            case "retroceder": k = KeyEvent.KEYCODE_MEDIA_REWIND; break;
            default: return fail("Ação desconhecida.");
        }
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, k));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, k));
        return ok("Comando de mídia enviado.");
    }
}
