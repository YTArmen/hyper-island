package de.robv.android.xposed;
public final class XSharedPreferences {
  public XSharedPreferences(String pkg, String name) {}
  public boolean getBoolean(String k, boolean d) { return d; } public int getInt(String k, int d) { return d; }
  public float getFloat(String k, float d) { return d; } public void reload() {} public boolean hasFileChanged() { return false; }
}
