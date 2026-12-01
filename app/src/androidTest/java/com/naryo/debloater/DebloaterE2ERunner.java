package com.naryo.debloater;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicReference;
import rikka.shizuku.Shizuku;

/** Real app + real Shizuku regression path. No mock connection and no third-party test runtime. */
public final class DebloaterE2ERunner extends Instrumentation {
    private MainActivity activity;
    private IBinder original;
    private final String pkg = "com.naryo.debloater";
    private interface Condition { boolean ready() throws Exception; }
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context target = getTargetContext();
            target.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("language","en").commit();
            Intent launch = new Intent(target,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity = (MainActivity) startActivitySync(launch);
            await("Shizuku and management must connect",45000, () -> Shizuku.pingBinder() && management() != null && management().asBinder().isBinderAlive());
            checkpoint("management-connected");
            original = management().asBinder();
            assertManagement();
            screenshot("01-management");

            AccessibilityNodeInfo search = awaitNodeByClass("android.widget.EditText",15000);
            Bundle query = new Bundle();
            query.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,pkg);
            require(search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,query),"Search text input failed");
            click("Debloater",15000);
            click("App activity",15000);
            checkpoint("activity-page-opened");
            click("Start monitoring this app",10000);
            click("Shizuku",10000);
            SharedPreferences prefs = target.getSharedPreferences("behavior",Context.MODE_PRIVATE);
            await("Collector must complete a real successful read: " + pkg,45000, () -> {
                assertManagement();
                String state = prefs.getString("state_"+pkg,"");
                return prefs.getLong("last_"+pkg,0)>0 && ("live".equals(state)||"snapshot".equals(state)||"limited".equals(state));
            });
            assertManagement();
            checkpoint("monitoring-collected-and-management-stable");
            screenshot("02-monitoring");

            // Exercise background/foreground without destroying/replacing the original Activity.
            shell("input keyevent KEYCODE_HOME");
            SystemClock.sleep(1500);
            shell("am start --activity-reorder-to-front -n com.naryo.debloater/.MainActivity");
            SystemClock.sleep(1000);
            assertManagement();
            require(BehaviorMonitorService.Companion.getRunning(),"Monitoring stopped after returning to foreground");
            click("Stop monitoring this app",15000);
            await("Monitoring must stop",12000, () -> !BehaviorMonitorService.Companion.getRunning());
            // This detects the original bug: stopping one service must not kill or replace management.
            SystemClock.sleep(1000);
            assertManagement();
            checkpoint("monitoring-stopped-and-management-stable");
            screenshot("03-monitoring-stopped");

            // A second start/stop detects stale service-cache callbacks left by teardown.
            click("Start monitoring this app",15000);
            click("Shizuku",10000);
            long secondStart = System.currentTimeMillis();
            await("Collector must reconnect for a second session",45000, () -> {
                assertManagement();
                return prefs.getLong("last_"+pkg,0)>=secondStart;
            });
            click("Stop monitoring this app",15000);
            await("Second session must stop",12000, () -> !BehaviorMonitorService.Companion.getRunning());
            assertManagement();
            result.putString("stream","DEBLOATER_E2E_PASS: launch, search, details, real Shizuku, monitoring, foreground return, stop and restart\n");
            finish(Activity.RESULT_OK,result);
        } catch(Throwable error) {
            screenshot("failure");
            StringWriter trace = new StringWriter(); error.printStackTrace(new PrintWriter(trace));
            result.putString("stream","DEBLOATER_E2E_FAIL\n"+trace);
            finish(Activity.RESULT_CANCELED,result);
        }
    }
    private void checkpoint(String name) {
        Bundle status = new Bundle(); status.putString("stream","E2E_STAGE: "+name+"\n"); sendStatus(0,status);
    }
    private void require(boolean value,String message) { if(!value) throw new AssertionError(message); }
    private void await(String name,long timeout,Condition condition) throws Exception {
        long end=SystemClock.elapsedRealtime()+timeout;
        while(SystemClock.elapsedRealtime()<end) { if(condition.ready()) return; SystemClock.sleep(250); }
        throw new AssertionError(name+" timed out; state="+getTargetContext().getSharedPreferences("behavior",Context.MODE_PRIVATE).getAll());
    }
    private IPackageService management() throws Exception {
        Field f=MainActivity.class.getDeclaredField("service"); f.setAccessible(true);
        AtomicReference<IPackageService> value=new AtomicReference<>();
        runOnMainSync(() -> { try { value.set((IPackageService)f.get(activity)); } catch(Exception e) { throw new RuntimeException(e); } });
        return value.get();
    }
    private void assertManagement() throws Exception {
        require(Shizuku.pingBinder(),"Shizuku server disconnected");
        IPackageService service=management();
        require(service!=null && service.asBinder().isBinderAlive(),"Management service died");
        require(original.equals(service.asBinder()),"Management service was unexpectedly replaced");
        Bundle user=service.execute("user","",-1,"en");
        require(user.getInt("user",-1)>=0,"Management command failed");
    }
    private AccessibilityNodeInfo find(AccessibilityNodeInfo node,String text,String cls) {
        if(node==null) return null;
        boolean match=text!=null ? text.equalsIgnoreCase(node.getText()==null?"":node.getText().toString()) : cls.contentEquals(node.getClassName()==null?"":node.getClassName());
        if(match) return node;
        for(int i=0;i<node.getChildCount();i++) { AccessibilityNodeInfo found=find(node.getChild(i),text,cls); if(found!=null) return found; }
        return null;
    }
    private AccessibilityNodeInfo awaitNodeByClass(String cls,long timeout) throws Exception {
        AtomicReference<AccessibilityNodeInfo> value=new AtomicReference<>();
        await("Find "+cls,timeout, () -> { value.set(find(getUiAutomation().getRootInActiveWindow(),null,cls)); return value.get()!=null; });
        return value.get();
    }
    private void click(String text,long timeout) throws Exception {
        await("Click "+text,timeout, () -> {
            AccessibilityNodeInfo node=find(getUiAutomation().getRootInActiveWindow(),text,null);
            if(node==null) return false;
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId());
            for(int i=0;node!=null && i<6;i++,node=node.getParent()) if(node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            return false;
        });
        waitForIdleSync();
        SystemClock.sleep(300);
    }
    private String shell(String command) throws Exception {
        try(ParcelFileDescriptor fd=getUiAutomation().executeShellCommand(command);
            ParcelFileDescriptor.AutoCloseInputStream input=new ParcelFileDescriptor.AutoCloseInputStream(fd);
            ByteArrayOutputStream output=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[4096]; int n;
            while((n=input.read(buffer))>=0) output.write(buffer,0,n);
            return output.toString("UTF-8");
        }
    }
    private void screenshot(String name) {
        try {
            File dir=new File(getTargetContext().getExternalFilesDir(null),"e2e"); dir.mkdirs();
            Bitmap bitmap=getUiAutomation().takeScreenshot();
            if(bitmap!=null) try(FileOutputStream out=new FileOutputStream(new File(dir,name+".png"))) { bitmap.compress(Bitmap.CompressFormat.PNG,100,out); bitmap.recycle(); }
        } catch(Exception ignored) { }
    }
}
