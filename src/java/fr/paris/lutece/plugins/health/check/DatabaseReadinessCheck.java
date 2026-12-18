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

import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

import fr.paris.lutece.portal.service.init.AppInit;
import fr.paris.lutece.portal.service.init.StartupState;

/**
 * MicroProfile Health Readiness check.
 * Exposed on /health/ready — can the instance take traffic? UP only when the Lutece services are started (state STARTED) and the
 * database is reachable: an instance still starting, or whose startup failed, is not ready.
 */
@Readiness
@ApplicationScoped
public class DatabaseReadinessCheck extends AbstractDatabaseCheck
{
    private Supplier<StartupState> _startupState = AppInit::getStartupState;

    @Override
    protected String getCheckName( )
    {
        return "database-readiness";
    }

    @Override
    public HealthCheckResponse call( )
    {
        // not started (starting or failed): not ready, the database is not queried. The probe is anonymous: status only
        if ( _startupState.get( ) != StartupState.STARTED )
        {
            return HealthCheckResponse.named( getCheckName( ) ).down( ).build( );
        }
        return super.call( );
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
