package com.attendance.repository;

import com.attendance.model.Student;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface StudentRepository extends MongoRepository<Student, String> {
    Optional<Student> findByStudentId(String studentId);
    Optional<Student> findByEmail(String email);
    boolean existsByStudentId(String studentId);
    boolean existsByEmail(String email);
    List<Student> findByDepartmentAndYearAndDivision(String dept, String year, String division);
    List<Student> findByDepartment(String dept);
    List<Student> findByEmail(String email, org.springframework.data.domain.Sort sort);
}
