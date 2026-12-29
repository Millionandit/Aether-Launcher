package com.aether.storebridge;

public class StoreModels {
    public static class StoreApp {
        public String packageName = "";
        public String title = "";
        public String developer = "";
        public String versionName = "";
        public long versionCode = 0L;
        public long sizeBytes = 0L;
        public String iconUrl = null;
        public int offerType = 1;
    }
    public static class StoreAuthState {
        public String mode = "none"; // none|anonymous|google
        public String email = "";
        public String authToken = "";
        public String aasToken = "";
    }
}
