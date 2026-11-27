package com.example.aifinance.profile;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InsurancePolicyRepository extends JpaRepository<InsurancePolicy, Long> {
    List<InsurancePolicy> findByUserIdOrderByName(Long userId);

    Optional<InsurancePolicy> findByUserIdAndNameIgnoreCase(Long userId, String name);
}
