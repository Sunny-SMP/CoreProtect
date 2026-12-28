package net.coreprotect.services;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class BuildMetadataTest {

    @Test
    void labelsTheCommitAndBranch() {
        assertEquals("commit 1a2b3c4, sunny", BuildMetadata.commitLabel("1a2b3c4", false, "-sunny"));
        assertEquals("commit 1a2b3c4-dirty, sunny", BuildMetadata.commitLabel("1a2b3c4", true, "-sunny"));
        assertEquals("commit 1a2b3c4", BuildMetadata.commitLabel("1a2b3c4", false, ""));
    }

    @Test
    void hasNoLabelWithoutACommit() {
        assertEquals("", BuildMetadata.commitLabel("unknown", false, "-sunny"));
    }
}
