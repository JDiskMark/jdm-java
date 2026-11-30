package org.metricus.jdm.cli;

import picocli.CommandLine.IVersionProvider;

import org.metricus.jdm.App;


public class VersionProvider implements IVersionProvider {
    @Override
    public String[] getVersion() throws Exception {
        return new String[]{
            "JDiskMark " + App.VERSION,
            " Java " + System.getProperty("java.version")
        };
    }
}