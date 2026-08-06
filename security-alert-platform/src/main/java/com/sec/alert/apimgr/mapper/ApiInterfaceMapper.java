package com.sec.alert.apimgr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sec.alert.apimgr.entity.ApiInterfaceEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

public interface ApiInterfaceMapper extends BaseMapper<ApiInterfaceEntity> {
    @Delete("DELETE FROM sec_api_interface WHERE deleted = 1 AND api_code = #{apiCode}")
    int purgeDeletedByApiCode(@Param("apiCode") String apiCode);

    @Delete("DELETE FROM sec_api_interface WHERE id = #{id}")
    int deletePermanentlyById(@Param("id") Long id);
}
