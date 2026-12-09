package com.sutra.api.web;

import java.util.List;

/**
 * Standard paginated collection envelope returned by versioned list endpoints.
 */
public record PagedResponse<T>(
        List<T> items,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext
) {
    public static <T> PagedResponse<T> of(List<T> items, int page, int size, long totalElements) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, size);
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / safeSize);
        boolean hasNext = safePage + 1 < totalPages;
        return new PagedResponse<>(items, safePage, safeSize, totalElements, totalPages, hasNext);
    }
}
