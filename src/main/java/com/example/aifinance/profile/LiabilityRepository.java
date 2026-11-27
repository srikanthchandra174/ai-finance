package com.example.aifinance.profile;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LiabilityRepository extends JpaRepository<Liability, Long> {
    List<Liability> findByUserIdOrderByName(Long userId);

    Optional<Liability> findByUserIdAndNameIgnoreCase(Long userId, String name);
}
