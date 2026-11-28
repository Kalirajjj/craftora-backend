package com.craftora.order.repository;

import com.craftora.order.model.StoreSetting;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StoreSettingRepository extends JpaRepository<StoreSetting, String> {
    List<StoreSetting> findAllByOrderByCodeAsc();
    List<StoreSetting> findAllByPublicVisibleTrueOrderByCodeAsc();
}
