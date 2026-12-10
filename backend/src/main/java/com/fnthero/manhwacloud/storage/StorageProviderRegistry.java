package com.fnthero.manhwacloud.storage;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class StorageProviderRegistry {

    private final Map<StorageType, StorageProvider> providers = new EnumMap<>(StorageType.class);

    public StorageProviderRegistry(List<StorageProvider> providerList) {
        for (StorageProvider provider : providerList) {
            providers.put(provider.supportedType(), provider);
        }
    }

    public StorageProvider getProvider(StorageType storageType) {
        StorageProvider provider = providers.get(storageType);
        if (provider == null) {
            throw new IllegalArgumentException("No StorageProvider registered for type: " + storageType);
        }
        return provider;
    }

    public StorageProvider getProvider(String storageTypeName) {
        return getProvider(StorageType.valueOf(storageTypeName));
    }
}
