/*
 * This file is part of spark.
 *
 *  Copyright (c) lucko (Luck) <luck@lucko.me>
 *  Copyright (c) contributors
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package me.lucko.spark.common.sampler;

import me.lucko.spark.common.SparkPlatform;
import me.lucko.spark.common.platform.PlatformInfo;
import me.lucko.spark.common.util.config.Configuration;

import java.util.function.Supplier;
import java.util.logging.Level;

public class BackgroundSamplerManager {

    private static final String OPTION_ENABLED = "backgroundProfiler";
    private static final String OPTION_ENGINE = "backgroundProfilerEngine";
    private static final String OPTION_INTERVAL = "backgroundProfilerInterval";
    private static final String OPTION_THREAD_GROUPER = "backgroundProfilerThreadGrouper";
    private static final String OPTION_THREAD_DUMPER = "backgroundProfilerThreadDumper";

    private final SparkPlatform platform;
    private final Configuration configuration;
    private final boolean supported;
    private final boolean enabled;
    private boolean closed = false; // guarded by this

    public BackgroundSamplerManager(SparkPlatform platform, Configuration configuration) {
        this.platform = platform;
        this.configuration = configuration;

        this.supported = this.platform.getPlugin().getPlatformInfo().getType() != PlatformInfo.Type.CLIENT;
        this.enabled = this.supported && this.configuration.getBoolean(OPTION_ENABLED, false); // GTNH: off by default
    }

    public void initialise() {
        // write the option down, so it's easy to find and turn on
        if (this.supported && !this.configuration.contains(OPTION_ENABLED)) {
            this.configuration.setBoolean(OPTION_ENABLED, false);
            this.configuration.save();
        }

        if (!this.enabled) {
            return;
        }

        this.platform.getPlugin().log(Level.INFO, "Starting background profiler...");
        try {
            startSampler();
        } catch (Throwable e) {
            this.platform.getPlugin().log(Level.WARNING, "Failed to start background profiler.", e);
        }
    }

    /**
     * Starts the background profiler again after another profiler ended, unless one is already running.
     *
     * @return true if it was restarted
     */
    public synchronized boolean restartBackgroundSampler() {
        if (!this.enabled || this.closed || this.platform.getSamplerContainer().getActiveSampler() != null) {
            return false;
        }
        try {
            startSampler();
            return true;
        } catch (Exception e) {
            this.platform.getPlugin().log(Level.WARNING, "Failed to restart the background profiler.", e);
            return false;
        }
    }

    /**
     * Stops restarts once the platform shuts down. Uploads that finish later would otherwise start a profiler nothing stops.
     */
    public synchronized void close() {
        this.closed = true;
    }

    private void startSampler() {
        boolean forceJavaEngine = this.configuration.getString(OPTION_ENGINE, "async").equals("java");

        Supplier<ThreadGrouper> threadGrouper = ThreadGrouper.parseConfigSetting(this.configuration.getString(OPTION_THREAD_GROUPER, "by-pool"));
        ThreadDumper threadDumper = ThreadDumper.parseConfigSetting(this.configuration.getString(OPTION_THREAD_DUMPER, "default"));
        if (threadDumper == null) {
            threadDumper = this.platform.getPlugin().getDefaultThreadDumper();
        }

        int interval = this.configuration.getInteger(OPTION_INTERVAL, 10);

        Sampler sampler = new SamplerBuilder()
              .background(true)
              .threadDumper(threadDumper)
              .threadGrouper(threadGrouper)
              .samplingInterval(interval)
              .forceJavaSampler(forceJavaEngine)
              .start(this.platform);

        try {
            this.platform.getSamplerContainer().setActiveSampler(sampler);
        } catch (IllegalStateException e) {
            sampler.stop(true); // another profiler started meanwhile: don't leave this one running unseen
            throw e;
        }
    }

}
