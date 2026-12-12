# 源代码是公开的，混淆没有意义，还会让诊断信息里的异常类名变成乱码
-dontobfuscate

# R8 会把结构相同的异常类合并成一个，诊断信息里就会出现不相干的类名，所以单独保留
-keep,allowshrinking class * extends java.lang.Throwable
