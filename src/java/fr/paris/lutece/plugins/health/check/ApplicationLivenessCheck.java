/*
 * Copyright (c) 2002-2026, City of Paris
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions
 * are met:
 *
 *  1. Redistributions of source code must retain the above copyright notice
 *     and the following disclaimer.
 *
 *  2. Redistributions in binary form must reproduce the above copyright notice
 *     and the following disclaimer in the documentation and/or other materials
 *     provided with the distribution.
 *
 *  3. Neither the name of 'Mairie de Paris' nor 'Lutece' nor the names of its
 *     contributors may be used to endorse or promote products derived from
 *     this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDERS OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 *
 * License 1.0
 */
package fr.paris.lutece.plugins.health.check;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.HealthCheckResponseBuilder;
import org.eclipse.microprofile.health.Liveness;

import fr.paris.lutece.portal.service.daemon.AppDaemonService;
import fr.paris.lutece.portal.service.init.AppInit;

/**
 * MicroProfile Health Liveness check of the Lutece webapp itself, exposed on /health/live.
 * Down only when a restart of the instance can repair it: webapp not loaded, threads in deadlock, or daemon coordinator thread dead (no daemon
 * runs anymore, for example after an OutOfMemoryError). A daemon whose schedule ended is only counted: a daemon that always fails must not
 * restart the site in a loop. It does not depend
 * on the database: an unavailable database is reported by the readiness check, which takes the instance out of the
 * traffic without restarting it (Lutece reconnects when the database is back).
 */
@Liveness
@ApplicationScoped
public class ApplicationLivenessCheck implements HealthCheck
{
    private static final Logger LOGGER = LogManager.getLogger( );
    private static final String HEALTHCHECK_NAME = "application-liveness";
    private static final String DATA_WEBAPP_LOADED = "webappLoaded";
    private static final String DATA_DEADLOCKED_THREADS = "deadlockedThreads";
    private static final String DATA_DAEMON_COORDINATOR_ALIVE = "daemonCoordinatorAlive";
    private static final String DATA_ENDED_DAEMON_SCHEDULES = "endedDaemonSchedules";

    private final AtomicBoolean _bDown = new AtomicBoolean( );
    private BooleanSupplier _daemonCoordinatorAlive = AppDaemonService::isDaemonCoordinatorAlive;
    private IntSupplier _endedDaemonSchedules = AppDaemonService::countEndedDaemonSchedules;

    /**
     * {@inheritDoc}
     */
    @Override
    public HealthCheckResponse call( )
    {
        boolean bLoaded = AppInit.isWebappSuccessfullyLoaded( );
        int nDeadlocked = countDeadlockedThreads( ManagementFactory.getThreadMXBean( ) );

        boolean bCoordinatorAlive = _daemonCoordinatorAlive.getAsBoolean( );

        // Counts only, never the daemon names: the probe may be anonymous and the names tell which plugins are installed
        HealthCheckResponseBuilder builder = HealthCheckResponse.named( HEALTHCHECK_NAME )
                .withData( DATA_WEBAPP_LOADED, bLoaded )
                .withData( DATA_DEADLOCKED_THREADS, nDeadlocked )
                .withData( DATA_DAEMON_COORDINATOR_ALIVE, bCoordinatorAlive )
                .withData( DATA_ENDED_DAEMON_SCHEDULES, _endedDaemonSchedules.getAsInt( ) );

        if ( bLoaded )
        {
            // not during the startup: the webapp is never loaded yet at the first probes
            logChange( nDeadlocked == 0 && bCoordinatorAlive, bCoordinatorAlive );
        }

        return builder.status( bLoaded && nDeadlocked == 0 && bCoordinatorAlive ).build( );
    }

    /**
     * Writes the change of the state of the check once. The probe only gives counts and the instance is about to be restarted: what blocks the threads
     * would be lost.
     *
     * @param bAlive
     *            the state
     * @param bCoordinatorAlive
     *            whether the coordinator of the daemons is alive
     */
    private void logChange( boolean bAlive, boolean bCoordinatorAlive )
    {
        if ( bAlive == !_bDown.getAndSet( !bAlive ) )
        {
            return;
        }

        if ( bAlive )
        {
            LOGGER.info( "Liveness check: the application is alive again" );
        }
        else
        {
            LOGGER.error( "Liveness check down, the instance may be restarted. {}Threads in deadlock: {}",
                    bCoordinatorAlive ? "" : "The coordinator of the daemons is stopped, no daemon runs anymore. ",
                    describeDeadlockedThreads( ManagementFactory.getThreadMXBean( ) ) );
        }
    }

    /**
     * Describes the threads in deadlock
     *
     * @param threadMXBean
     *            the thread management bean of the JVM
     * @return for each thread its name, the lock it waits for, the owner of this lock and the first lines of its stack, "none" if there is no deadlock
     */
    static String describeDeadlockedThreads( ThreadMXBean threadMXBean )
    {
        long [ ] ids = findDeadlockedThreads( threadMXBean );
        return ids == null ? "none"
                : Arrays.stream( threadMXBean.getThreadInfo( ids, Integer.MAX_VALUE ) ).filter( Objects::nonNull ).map( ThreadInfo::toString )
                        .collect( Collectors.joining( "\n", "\n", "" ) );
    }

    void setDaemonCoordinatorAlive( BooleanSupplier daemonCoordinatorAlive )
    {
        _daemonCoordinatorAlive = daemonCoordinatorAlive;
    }

    void setEndedDaemonSchedules( IntSupplier endedDaemonSchedules )
    {
        _endedDaemonSchedules = endedDaemonSchedules;
    }

    /**
     * Counts the threads in deadlock, waiting for monitors or ownable synchronizers
     *
     * @param threadMXBean
     *            the thread management bean of the JVM
     * @return the number of threads in deadlock, 0 if none
     */
    static int countDeadlockedThreads( ThreadMXBean threadMXBean )
    {
        long [ ] ids = findDeadlockedThreads( threadMXBean );
        return ( ids == null ) ? 0 : ids.length;
    }

    private static long [ ] findDeadlockedThreads( ThreadMXBean threadMXBean )
    {
        return threadMXBean.isSynchronizerUsageSupported( ) ? threadMXBean.findDeadlockedThreads( ) : threadMXBean.findMonitorDeadlockedThreads( );
    }
}
