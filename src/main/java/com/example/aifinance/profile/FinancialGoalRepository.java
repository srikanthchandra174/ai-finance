package com.example.aifinance.profile;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FinancialGoalRepository extends JpaRepository<FinancialGoal, Long> {
    List<FinancialGoal> findByUserIdOrderByName(Long userId);

    Optional<FinancialGoal> findByUserIdAndNameIgnoreCase(Long userId, String name);
}
