package android.app;
interface IServiceConnection {
    void connected(in android.content.ComponentName name, IBinder service, boolean dead);
}
