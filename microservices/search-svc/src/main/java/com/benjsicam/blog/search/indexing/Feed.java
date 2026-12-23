package com.benjsicam.blog.search.indexing;

import com.benjsicam.blog.proto.search.RecordType;

/** The search feed of the records of a type. */
public record Feed(RecordType type, FeedClient client) {}
