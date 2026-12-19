package org.itmo.backend.api;

import org.itmo.backend.clickhouse.CHServiceRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestMapping;

import static org.itmo.backend.utils.ExceptionUtils.found;

@RestController
@RequestMapping("/users")
public class UserController {
    private final CHServiceRepository repository;

    public UserController(CHServiceRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getUser(@PathVariable("id") long id) {
        return found(repository.findUserById(id));
    }
}
