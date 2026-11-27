package com.example.aifinance.profile;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AssetRepository extends JpaRepository<Asset, Long> {
    List<Asset> findByUserIdOrderByName(Long userId);

    Optional<Asset> findByUserIdAndNameIgnoreCase(Long userId, String name);
}
