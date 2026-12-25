package com.superagent.web.file;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.file.FileStorageDto;
import com.superagent.api.file.FileStorageRequests;
import com.superagent.api.file.SaveFileStorageRequest;
import com.superagent.files.FileStorageService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Where Files keeps content (admin-only: under /admin, see SecurityConfig). */
@RestController
public class FileStorageController {

    private final FileStorageService storage;

    public FileStorageController(FileStorageService storage) {
        this.storage = storage;
    }

    @GetMapping(ApiPaths.FILE_STORAGE)
    public ApiResponse<FileStorageDto> get() {
        return ApiResponse.ok(storage.view());
    }

    /** Checks the settings with a real write, read and delete, then makes this store the one new files go to. */
    @PutMapping(ApiPaths.FILE_STORAGE)
    public ApiResponse<FileStorageDto> save(@RequestBody SaveFileStorageRequest request) {
        return ApiResponse.ok(storage.save(request.type(), request.values()));
    }

    @PostMapping(ApiPaths.FILE_STORAGE + "/test")
    public ApiResponse<Void> test(@RequestBody SaveFileStorageRequest request) {
        storage.test(request.type(), request.values());
        return ApiResponse.empty();
    }

    /** Moves every file of an earlier channel to the active one, in the background. */
    @PostMapping(ApiPaths.FILE_STORAGE + "/migrate")
    public ApiResponse<FileStorageDto> migrate(@RequestBody FileStorageRequests.StartMigration request,
                                               Authentication auth) {
        return ApiResponse.ok(storage.startMigration(request.from(), auth.getName()));
    }

    /** Retires a channel with no files left in it. */
    @DeleteMapping(ApiPaths.FILE_STORAGE + "/channels/{id}")
    public ApiResponse<FileStorageDto> deleteChannel(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(storage.deleteChannel(id, auth.getName()));
    }

    @PutMapping(ApiPaths.FILE_STORAGE + "/trash")
    public ApiResponse<FileStorageDto> saveTrashRetention(@RequestBody FileStorageRequests.TrashRetention request,
                                                          Authentication auth) {
        return ApiResponse.ok(storage.saveTrashRetention(request.days(), auth.getName()));
    }
}
