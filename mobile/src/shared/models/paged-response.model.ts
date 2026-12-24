// Copied from frontend/src/app/core/models/paged-response.model.ts.

/** Generic paginated response wrapper; matches backend PagedResponse<T>. */
export interface PagedResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
}
