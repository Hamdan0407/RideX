package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** PostgreSQL owns the authoritative current position; H2 exercises the portable schema in unit tests. */
public class V12__driver_location_postgis extends BaseJavaMigration {
    @Override public void migrate(Context context) throws Exception {
        if(!"PostgreSQL".equalsIgnoreCase(context.getConnection().getMetaData().getDatabaseProductName()))return;
        try(Statement sql=context.getConnection().createStatement()){
            sql.execute("create extension if not exists postgis");
            sql.execute("alter table driver_availability add column position geography(Point,4326)");
            sql.execute("create index driver_availability_position_idx on driver_availability using gist(position)");
        }
    }
}
