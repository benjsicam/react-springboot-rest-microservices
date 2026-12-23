package com.benjsicam.blog.search.opensearch;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The part of a hit's document that a search reads: which record it is. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record HitSource(String type, String id) {}
