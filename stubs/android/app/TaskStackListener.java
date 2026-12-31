package android.app;
/** Yalnız derleme için; gerçek sınıf telefonda. */
public abstract class TaskStackListener {
    public void onActivityRestartAttempt(ActivityManager.RunningTaskInfo t, boolean home, boolean cleared, boolean visible) { }
    public void onTaskDisplayChanged(int taskId, int newDisplayId) { }
    public void onTaskMovedToFront(ActivityManager.RunningTaskInfo t) { }
    public void onTaskStackChanged() { }
}
