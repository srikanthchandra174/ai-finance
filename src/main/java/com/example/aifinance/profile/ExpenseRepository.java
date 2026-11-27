package com.example.aifinance.profile;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExpenseRepository extends JpaRepository<Expense, Long> {
    List<Expense> findByUserIdOrderByName(Long userId);

    Optional<Expense> findByUserIdAndNameIgnoreCase(Long userId, String name);
}
