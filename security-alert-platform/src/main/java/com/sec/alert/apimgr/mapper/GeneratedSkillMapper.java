package com.sec.alert.apimgr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sec.alert.apimgr.entity.GeneratedSkillEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface GeneratedSkillMapper extends BaseMapper<GeneratedSkillEntity> {
    @Select("SELECT * FROM sec_generated_skill WHERE source_type = #{sourceType} AND source_id = #{sourceId} LIMIT 1")
    GeneratedSkillEntity selectBySourceIncludingDeleted(@Param("sourceType") String sourceType,
                                                        @Param("sourceId") Long sourceId);

    @Update("UPDATE sec_generated_skill SET skill_name = #{skillName}, description = #{description}, "
            + "source_type = #{sourceType}, source_id = #{sourceId}, protocol = #{protocol}, files_json = #{filesJson}, "
            + "environment_variables_json = #{environmentVariablesJson}, operator = #{operator}, "
            + "update_time = CURRENT_TIMESTAMP, deleted = 0 WHERE id = #{id} AND deleted = 1")
    int revive(GeneratedSkillEntity entity);
}
