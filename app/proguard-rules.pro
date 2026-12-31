# Rhino's optional JavaBean-to-JSON converter targets desktop JDK types absent on Android.
# NewPipe executes JavaScript; it does not expose JavaBean objects to that converter.
-dontwarn java.beans.BeanDescriptor
-dontwarn java.beans.BeanInfo
-dontwarn java.beans.IntrospectionException
-dontwarn java.beans.Introspector
-dontwarn java.beans.PropertyDescriptor
-keep class org.rivu.app.Bekko { *; }
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Room creates WorkManager's generated database by reflection. Retaining its
# class name alone lets R8 full mode remove the no-argument constructor.
-keep class androidx.work.impl.WorkDatabase_Impl {
    public <init>();
}
