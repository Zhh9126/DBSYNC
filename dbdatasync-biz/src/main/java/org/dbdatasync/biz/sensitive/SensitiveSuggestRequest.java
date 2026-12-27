package org.dbdatasync.biz.sensitive;

import java.util.List;

public class SensitiveSuggestRequest {

    private List<SensitiveColumn> columns;

    public List<SensitiveColumn> getColumns() {
        return columns;
    }

    public void setColumns(List<SensitiveColumn> columns) {
        this.columns = columns;
    }
}
