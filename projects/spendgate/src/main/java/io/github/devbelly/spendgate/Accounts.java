package io.github.devbelly.spendgate;

import java.util.List;

final class Accounts {
    static final List<Employee> USERS = List.of(
            new Employee("lin", "林宇", "Engineering", "研发部", false),
            new Employee("mei", "梅青", "Engineering", "研发部", true),
            new Employee("rui", "宋睿", "Operations", "运营部", false),
            new Employee("wen", "方文", "Operations", "运营部", true));

    static Employee byUsername(String username) {
        return USERS.stream().filter(user -> user.username().equals(username)).findFirst().orElseThrow();
    }

    record Employee(String username, String name, String department, String departmentName, boolean reviewer) {}
}
