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

import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.HealthCheckResponseBuilder;
import org.eclipse.microprofile.health.Startup;

import fr.paris.lutece.portal.service.init.AppInit;
import fr.paris.lutece.portal.service.init.StartupState;

/**
 * MicroProfile Health Startup check for Lutece webapp initialization.
 * Exposed on /health/started — checked once at boot, not repeatedly.
 */
@Startup
@ApplicationScoped
public class WebappStartupCheck implements HealthCheck
{
    private static final String HEALTHCHECK_NAME = "webappSuccessfullyLoaded-startup";

    private Supplier<StartupState> _startupState = AppInit::getStartupState;

    @Override
    public HealthCheckResponse call( )
    {
        HealthCheckResponseBuilder builder = HealthCheckResponse.named( HEALTHCHECK_NAME );

        // UP once the Lutece services are started; DOWN while they are starting and after a failed startup (final)
        boolean loaded = _startupState.get( ) == StartupState.STARTED;

        builder.status( loaded );

        if ( !loaded )
        {
            String cause = AppInit.getLoadingFailureCause( );
            String details = AppInit.getLoadingFailureDetails( );

            if ( cause != null )
            {
                builder.withData( "cause", cause );
            }
            if ( details != null )
            {
                builder.withData( "details", details );
            }
        }

        return builder.build( );
    }

    /**
     * Sets the source of the startup state (tests)
     *
     * @param startupState
     *            the source of the startup state
     */
    void setStartupState( Supplier<StartupState> startupState )
    {
        _startupState = startupState;
    }
}
