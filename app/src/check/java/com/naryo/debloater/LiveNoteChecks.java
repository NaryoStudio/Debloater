package com.naryo.debloater;

/** Dependency-free JVM checks against the production Kotlin callback parser. */
public final class LiveNoteChecks {
    private static void expect(boolean value) {
        if (!value) throw new AssertionError("Incorrect AppOps callback interpretation");
    }
    public static void main(String[] args) {
        LiveNote old = LiveNote.Companion.parse(new Object[]{7,10001,"com.example.app",1});
        expect(old.getFlags() == null && old.getMode() == 1);
        LiveNote attributed = LiveNote.Companion.parse(new Object[]{7,10001,"com.example.app","tag",1,0});
        expect("com.example.app".equals(attributed.getPkg()) && Integer.valueOf(1).equals(attributed.getFlags()) && attributed.getMode() == 0);
        LiveNote virtual = LiveNote.Companion.parse(new Object[]{"android:camera",10001,"com.example.app","tag",42,8,1});
        expect(Integer.valueOf(8).equals(virtual.getFlags()) && virtual.getMode() == 1);
        boolean rejected = false;
        try { LiveNote.Companion.parse(new Object[]{7,10001,"com.example.app",0,0}); }
        catch (IllegalArgumentException expected) { rejected = true; }
        expect(rejected);
        System.out.println("4 AppOps callback compatibility checks passed");
    }
}
