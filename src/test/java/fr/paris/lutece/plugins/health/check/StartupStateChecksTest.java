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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import fr.paris.lutece.plugins.health.test.TestHealthCheckResponseProvider;
import fr.paris.lutece.portal.service.init.AppInit;
import fr.paris.lutece.portal.service.init.StartupState;

/**
 * Readiness and startup checks follow the startup state of the Lutece services
 */
class StartupStateChecksTest
{
    @BeforeAll
    static void setUp( )
    {
        HealthCheckResponse.setResponseProvider( new TestHealthCheckResponseProvider( ) );
    }

    @Test
    void testReadinessDownWhileNotStarted( )
    {
        for ( StartupState state : new StartupState [ ] {
                StartupState.STARTING, StartupState.FAILED
        } )
        {
            DatabaseReadinessCheck check = new DatabaseReadinessCheck( );
            check.setStartupState( ( ) -> state );
            // not initialized on purpose: the database must not be queried when the services are not started
            HealthCheckResponse response = check.call( );
            assertEquals( HealthCheckResponse.Status.DOWN, response.getStatus( ), state.name( ) );
            assertEquals( "database-readiness", response.getName( ) );
            // anonymous probe: status only
            assertTrue( response.getData( ).map( Map::isEmpty ).orElse( true ) );
        }
    }

    @Test
    void testReadinessQueriesTheDatabaseOnceStarted( )
    {
        DatabaseReadinessCheck check = new DatabaseReadinessCheck( );
        check.setStartupState( ( ) -> StartupState.STARTED );
        check.init( );
        // no database in the unit tests: started but database not reachable, DOWN through the database query
        HealthCheckResponse response = check.call( );
        assertEquals( HealthCheckResponse.Status.DOWN, response.getStatus( ) );
        boolean bQueried = Thread.getAllStackTraces( ).keySet( ).stream( ).anyMatch( t -> t.getName( ).startsWith( "health-database-check-" ) );
        assertTrue( bQueried, "the database was not queried" );
        check.shutdown( );
    }

    @Test
    void testDefaultReadsTheCoreState( )
    {
        // AppInit has not run in the tests: STARTING, so neither ready nor started
        assertEquals( HealthCheckResponse.Status.DOWN, new DatabaseReadinessCheck( ).call( ).getStatus( ) );
        assertEquals( HealthCheckResponse.Status.DOWN, new WebappStartupCheck( ).call( ).getStatus( ) );
    }

    @Test
    void testStartupFollowsTheState( )
    {
        AtomicReference<StartupState> state = new AtomicReference<>( StartupState.STARTING );
        WebappStartupCheck check = new WebappStartupCheck( );
        check.setStartupState( state::get );

        assertEquals( HealthCheckResponse.Status.DOWN, check.call( ).getStatus( ) );
        state.set( StartupState.FAILED );
        assertEquals( HealthCheckResponse.Status.DOWN, check.call( ).getStatus( ) );
        state.set( StartupState.STARTED );
        HealthCheckResponse response = check.call( );
        assertEquals( HealthCheckResponse.Status.UP, response.getStatus( ) );
        assertFalse( response.getData( ).map( m -> m.containsKey( "cause" ) ).orElse( false ) );
    }

    @Test
    void testFailedStartupGivesOnlyAGenericStatus( ) throws ReflectiveOperationException
    {
        // a failed init, as the core records it
        Field fieldStatus = AppInit.class.getDeclaredField( "_status" );
        fieldStatus.setAccessible( true );
        Object status = fieldStatus.get( null );
        Map<Field, Object> saved = new HashMap<>( );
        for ( Field field : status.getClass( ).getDeclaredFields( ) )
        {
            field.setAccessible( true );
            saved.put( field, field.get( status ) );
        }
        Method failed = status.getClass( ).getDeclaredMethod( "failed", Throwable.class );
        failed.setAccessible( true );
        try
        {
            failed.invoke( status, new SQLException( "Cannot connect to jdbc:mariadb://db.internal:3306/lutece user=lutece",
                    new SQLException( "SELECT id_user FROM core_admin_user" ) ) );
            assertEquals( StartupState.FAILED, AppInit.getStartupState( ) );
            assertTrue( AppInit.getLoadingFailureCause( ).contains( "jdbc:" ) );

            HealthCheckResponse response = new WebappStartupCheck( ).call( );

            assertEquals( HealthCheckResponse.Status.DOWN, response.getStatus( ) );
            Map<String, Object> data = response.getData( ).orElse( Map.of( ) );
            assertEquals( Map.of( WebappStartupCheck.DATA_STATUS, WebappStartupCheck.STATUS_STARTUP_FAILED ), data );
            assertFalse( data.values( ).stream( ).map( String::valueOf ).anyMatch( v -> v.contains( "jdbc:" ) || v.contains( "SELECT" ) ) );

            // while starting: status only
            WebappStartupCheck check = new WebappStartupCheck( );
            check.setStartupState( ( ) -> StartupState.STARTING );
            assertTrue( check.call( ).getData( ).map( Map::isEmpty ).orElse( true ) );
        }
        finally
        {
            for ( Map.Entry<Field, Object> entry : saved.entrySet( ) )
            {
                entry.getKey( ).set( status, entry.getValue( ) );
            }
        }
    }
}
