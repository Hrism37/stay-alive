# Add project specific ProGuard rules here.
# Keep Shizuku UserService entry points if shrinking is ever enabled.
-keep class com.example.keepdata.shell.ShellService { *; }
-keep class com.example.keepdata.shell.IShellService { *; }
