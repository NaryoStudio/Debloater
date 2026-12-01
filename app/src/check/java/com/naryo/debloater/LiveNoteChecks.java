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
        expect(!UserServiceIdentity.management(0).equals(UserServiceIdentity.monitoring(0)));
        expect(UserServiceIdentity.management(0).equals(UserServiceIdentity.management(0)));
        expect(!UserServiceIdentity.monitoring(0).equals(UserServiceIdentity.monitoring(10)));
        expect(PackageNamesKt.getPackageNamePattern().matches("android") &&
            PackageNamesKt.getPackageNamePattern().matches("oplus") &&
            PackageNamesKt.getPackageNamePattern().matches("com.example.app") &&
            !PackageNamesKt.getPackageNamePattern().matches("com.example;id") &&
            !PackageNamesKt.getPackageNamePattern().matches("oplus\n") &&
            !PackageNamesKt.getPackageNamePattern().matches("--user"));
        ServiceRetryPolicy retry = new ServiceRetryPolicy();
        expect(Long.valueOf(1000).equals(retry.nextDelay(0)) && Long.valueOf(2000).equals(retry.nextDelay(1)) &&
            Long.valueOf(4000).equals(retry.nextDelay(2)) && retry.nextDelay(3) == null);
        retry.connected(4);
        expect(retry.nextDelay(5) == null);
        retry.connected(10);
        expect(Long.valueOf(1000).equals(retry.nextDelay(30010)));
        retry.reset();
        expect(Long.valueOf(1000).equals(retry.nextDelay(30011)));
        System.out.println("4 AppOps callback checks and 8 service/package regression checks passed");
    }
}
