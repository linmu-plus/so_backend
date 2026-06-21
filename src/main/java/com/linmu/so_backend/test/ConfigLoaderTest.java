// package com.linmu.so_backend.test;

// import com.linmu.so_backend.ConfigLoader;
// import com.linmu.so_backend.ConfigItem;
// import java.util.List;
// import org.springframework.stereotype.Component;
// import org.springframework.beans.factory.annotation.Autowired;

// @Component
// public class ConfigLoaderTest {
//     private ConfigLoader loader;

//     @Autowired
//     public ConfigLoaderTest(ConfigLoader loader) {
//         this.loader = loader;
//         testLoadConfigItems();
//     }

//     public void testLoadConfigItems() {
//         List<ConfigItem> items = loader.getConfigItems();
//         System.out.println("-".repeat(30));
//         System.out.println("Loaded " + items.size() + " config items.");
//         items.forEach(System.out::println);
//         System.out.println("-".repeat(30));
//     }
// }
