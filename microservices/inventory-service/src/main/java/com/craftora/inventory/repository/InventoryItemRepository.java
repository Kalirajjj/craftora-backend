package com.craftora.inventory.repository;

import com.craftora.inventory.model.InventoryItem;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface InventoryItemRepository extends JpaRepository<InventoryItem, Long> {
    Optional<InventoryItem> findByProductId(Long productId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM InventoryItem i WHERE i.productId = :productId")
    Optional<InventoryItem> findByProductIdForUpdate(@Param("productId") Long productId);

    /**
     * Creates the stock record for a product that doesn't have one yet (e.g. a product just added
     * in admin). Does nothing if another request created it first, so it is safe under concurrency.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "INSERT INTO inventory_items (product_id, available_stock, reserved_stock, reorder_threshold, updated_at) "
            + "VALUES (:productId, :stock, 0, 5, NOW()) ON CONFLICT (product_id) DO NOTHING", nativeQuery = true)
    int insertIfMissing(@Param("productId") Long productId, @Param("stock") int stock);
}
