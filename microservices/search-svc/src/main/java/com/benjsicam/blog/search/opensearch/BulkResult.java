package com.benjsicam.blog.search.opensearch;

import java.util.List;
import java.util.Map;

/**
 * What the indexer reads of a bulk request's answer.
 *
 * @param failed the ids of the actions that failed
 * @param failures how many actions failed, by error type
 */
public record BulkResult(List<String> failed, Map<String, Integer> failures) {}
