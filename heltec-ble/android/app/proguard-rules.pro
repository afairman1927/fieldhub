# Preserve Fragment default constructors for FragmentManager restoration under R8
-keep public class com.fieldhub.ble.**Fragment {
    public <init>();
}
-keep public class com.fieldhub.ble.MainActivity
-keep public class com.fieldhub.ble.WardriveForegroundService
