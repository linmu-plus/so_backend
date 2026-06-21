package com.linmu.so_backend;

import lombok.Data;
import lombok.experimental.Accessors;

@Data
@Accessors(chain = true)
public class ConfigItem {
    private String key;
    private String description;
    private String value;
}
