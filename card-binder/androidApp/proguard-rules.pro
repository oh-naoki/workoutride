# Room (KMP) は生成コードをリフレクションなしで参照するが、念のため Database 実装を保持
-keep class * extends androidx.room.RoomDatabase { <init>(); }
