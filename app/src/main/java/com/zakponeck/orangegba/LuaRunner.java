package com.zakponeck.orangegba;

import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.ZeroArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

/**
 * Lua real (LuaJ 3.0.1, MIT, Lua 5.2) en caja de arena: sin io/os/java.
 * API para scripts de Brandon:
 *   orange.press("A") orange.release("A") orange.tap("A", 10)
 *   orange.wait(60)  -- cuadros (~1 segundo)
 *   orange.peek(0x123) -- byte de RAM del sistema o -1
 *   orange.log("hola")  print(...) también va al registro
 */
public final class LuaRunner {
    public interface Host {
        void press(String button, boolean down);
        int peek(int offset);
        void log(String line);
        boolean stopped();
    }

    private LuaRunner() {}

    public static String run(String script, Host host) {
        StringBuilder out = new StringBuilder();
        try {
            Globals g = JsePlatform.standardGlobals();
            // Caja de arena: fuera acceso a archivos, sistema y Java.
            for (String bad : new String[]{"io", "os", "luajava", "package", "require",
                    "dofile", "loadfile", "load", "loadstring", "debug", "coroutine"})
                g.set(bad, LuaValue.NIL);
            LuaTable orange = new LuaTable();
            orange.set("press", new OneArgFunction() {
                @Override public LuaValue call(LuaValue a) {
                    host.press(a.checkjstring(), true); return LuaValue.NIL;
                }
            });
            orange.set("release", new OneArgFunction() {
                @Override public LuaValue call(LuaValue a) {
                    host.press(a.checkjstring(), false); return LuaValue.NIL;
                }
            });
            orange.set("tap", new TwoArgFunction() {
                @Override public LuaValue call(LuaValue a, LuaValue b) {
                    host.press(a.checkjstring(), true);
                    waitFrames(b.isnil() ? 10 : b.checkint(), host);
                    host.press(a.checkjstring(), false);
                    return LuaValue.NIL;
                }
            });
            orange.set("wait", new OneArgFunction() {
                @Override public LuaValue call(LuaValue a) {
                    waitFrames(a.checkint(), host); return LuaValue.NIL;
                }
            });
            orange.set("peek", new OneArgFunction() {
                @Override public LuaValue call(LuaValue a) {
                    return LuaValue.valueOf(host.peek(a.checkint()));
                }
            });
            orange.set("log", new OneArgFunction() {
                @Override public LuaValue call(LuaValue a) {
                    String line = a.tojstring();
                    out.append(line).append('\n');
                    host.log(line);
                    return LuaValue.NIL;
                }
            });
            g.set("orange", orange);
            g.set("print", new org.luaj.vm2.lib.VarArgFunction() {
                @Override public LuaValue invoke(org.luaj.vm2.Varargs args) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 1; i <= args.narg(); i++) {
                        if (i > 1) sb.append('\t');
                        sb.append(args.arg(i).tojstring());
                    }
                    out.append(sb).append('\n');
                    host.log(sb.toString());
                    return LuaValue.NIL;
                }
            });
            LuaValue chunk = g.load(script, "orange-lua");
            chunk.call();
            if (out.length() == 0) out.append("✅ Script Lua terminó sin salida");
            else out.insert(0, "✅ Script Lua terminó\n");
        } catch (Exception e) {
            out.append("❌ Lua: ").append(e.getMessage());
        }
        return out.toString();
    }

    private static void waitFrames(int frames, Host host) {
        int f = Math.max(0, Math.min(frames, 60 * 600));
        long ms = f * 1000L / 60;
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end && !host.stopped()) {
            try { Thread.sleep(Math.min(50, Math.max(1, end - System.currentTimeMillis()))); }
            catch (InterruptedException e) { return; }
        }
    }
}
