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

import java.util.NoSuchElementException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.HealthCheckResponseBuilder;

import fr.paris.lutece.portal.service.util.RepeatedErrorLog;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import fr.paris.lutece.util.sql.DAOUtil;

/**
 * Base class for database health checks.
 * Executes a validation query on the default connection pool with a configurable timeout and reports connectivity
 * and response time.
 */
abstract class AbstractDatabaseCheck implements HealthCheck
{
    private static final Logger LOGGER = LogManager.getLogger( );
    private static final RepeatedErrorLog DATABASE_ERRORS = new RepeatedErrorLog( LOGGER );
    private static final String THREAD_NAME_PREFIX = "health-database-check-";
    private static final AtomicInteger THREAD_COUNT = new AtomicInteger( );

    @Inject
    @ConfigProperty( name = "portal.checkvalidconnectionsql", defaultValue = "SELECT 1" )
    private String _strValidationQuery;

    @Inject
    @ConfigProperty( name = "healthcheck.database.timeoutMs", defaultValue = "5000" )
    private long _lTimeoutMs;

    // Runs the validation query under a timeout. Cached pool: an idle thread is reused by the next probe, and a query
    // hung past the timeout does not block the next probes, which get another thread
    private ExecutorService _executor;

    protected abstract String getCheckName( );

    /**
     * Creates the pool of the validation queries
     */
    @PostConstruct
    void init( )
    {
        _executor = Executors.newCachedThreadPool( runnable -> {
            Thread thread = new Thread( runnable, THREAD_NAME_PREFIX + THREAD_COUNT.incrementAndGet( ) );
            thread.setDaemon( true );
            return thread;
        } );
    }

    /**
     * Stops the pool of the validation queries
     */
    @PreDestroy
    void shutdown( )
    {
        if ( _executor != null )
        {
            _executor.shutdownNow( );
        }
    }

    /**
     * Gets the pool of the validation queries
     *
     * @return the pool, null before {@link #init( )}
     */
    ExecutorService getExecutor( )
    {
        return _executor;
    }

    @Override
    public HealthCheckResponse call( )
    {
        HealthCheckResponseBuilder builder = HealthCheckResponse.named( getCheckName( ) );

        long start = System.nanoTime( );

        Future<Boolean> future;
        try
        {
            future = _executor.submit( ( ) -> {
                try ( DAOUtil daoUtil = new DAOUtil( _strValidationQuery ) )
                {
                    daoUtil.executeQuery( );
                    return daoUtil.next( );
                }
            } );
        }
        catch( RejectedExecutionException e )
        {
            // Bean being destroyed: the instance is stopping
            return builder.down( ).withData( "error", "Health check stopped" ).build( );
        }

        // The probes are anonymous: the response only gives the status, the query, the response time and the errors are logged
        try
        {
            boolean reachable = future.get( _lTimeoutMs, TimeUnit.MILLISECONDS );

            long durationMs = ( System.nanoTime( ) - start ) / 1_000_000;
            LOGGER.debug( "Health check {} : query '{}' answered in {} ms", getCheckName( ), _strValidationQuery, durationMs );

            if ( reachable )
            {
                long lFailures = DATABASE_ERRORS.end( getCheckName( ) );

                if ( lFailures > 0 )
                {
                    LOGGER.info( "Health check {} : the database answers again after {} failure(s) on this instance", getCheckName( ), lFailures );
                }
            }
            else
            {
                DATABASE_ERRORS.errorWithoutException( getCheckName( ), "Health check " + getCheckName( ) + " : the validation query returned no row",
                        new NoSuchElementException( ) );
            }

            return builder.status( reachable ).build( );
        }
        catch( TimeoutException e )
        {
            future.cancel( true );

            // one line, then a count: the probes come every few seconds
            DATABASE_ERRORS.errorWithoutException( getCheckName( ),
                    "Health check " + getCheckName( ) + " : the database did not answer within " + _lTimeoutMs + " ms", e );

            return builder.down( ).build( );
        }
        catch( ExecutionException e )
        {
            DATABASE_ERRORS.error( getCheckName( ), "Health check " + getCheckName( ) + " : the validation query failed",
                    e.getCause( ) != null ? e.getCause( ) : e );

            return builder.down( ).build( );
        }
        catch( InterruptedException e )
        {
            Thread.currentThread( ).interrupt( );

            return builder.down( ).build( );
        }
    }
}
