package com.superagent.event.orgsync;

import java.util.List;

/** The company directory as an office suite reports it: departments (parents by external id) and people. */
public record DirectorySnapshot(List<Dept> departments, List<Person> people) {

    public record Dept(String id, String name, String parentId) {
    }

    /** {@code departmentIds} in the suite's order, the first being the main one; {@code active} false = left. */
    public record Person(String id, String name, String email, String phone, String title, List<String> departmentIds,
                         String managerId, boolean active) {
    }
}
